# Deploy y actualización

Guía de instalación y actualización de **Haul**. Ejecuta los comandos de Compose desde `backend/`. La [imagen oficial de GitHub Container Registry](https://github.com/borborborja/haul/pkgs/container/haul) incluye la web, el servidor y las migraciones de PocketBase. Docker selecciona la variante para Linux x86-64 o ARM64 según la CPU del servidor.

## Usuarios y listas

Un invitado puede crear y compartir listas cuando el servidor permite el acceso sin cuenta. Para recuperar las listas en otro dispositivo, guarda la cuenta en Ajustes o abre un código de invitación en el mismo servidor. La opción de unirse conserva la lista anterior. Trata cada invitación como un permiso de edición.

El servidor elimina las identidades de invitado sin listas tras 90 días de inactividad.

## Qué etiqueta usar

| Imagen | Publicación |
|---|---|
| `ghcr.io/borborborja/haul:1.18.0` | Versión fijada por el tag de Git `v1.18.0` |
| `ghcr.io/borborborja/haul:1.18` | Versión más reciente de la serie 1.18 |
| `ghcr.io/borborborja/haul:main` | Cada cambio del servidor o la web en `main` |
| `ghcr.io/borborborja/haul:latest` | Compilaciones de `main` y de versiones etiquetadas |
| `ghcr.io/borborborja/haul:sha-<sha>` | Compilación identificada por el hash corto del commit |

Para evitar actualizaciones inesperadas, fija `SHOPLIST_IMAGE=ghcr.io/borborborja/haul:1.18.0` en `.env`. Cambia esta variable antes de instalar otra versión.

## Primer despliegue

1. Copia `.env.example` a `.env` y configura `DOMAIN`. Si quieres correo, rellena también las variables SMTP.
2. Ejecuta `docker compose -f compose.production.yml up -d`.
3. Abre `https://tu-dominio/admin`, configura la instancia y crea la cuenta de administración.
4. Abre la web y usa esa misma dirección de servidor en Android. Los enlaces y códigos QR se generan desde la dirección configurada.

## Actualizar a una versión nueva

Haz una [copia de seguridad](#backup-de-datos) y conserva el volumen montado en `/pb_data`. Para actualizar la web y PocketBase basta con recrear el servicio `shoplist`.

```sh
docker compose -f compose.production.yml pull shoplist
docker compose -f compose.production.yml up -d --no-deps shoplist
docker compose -f compose.production.yml ps shoplist
docker compose -f compose.production.yml exec -T shoplist wget -qO- http://127.0.0.1:8090/api/shoplist/health
```

### Gestión de listas en 1.18

Actualiza el servidor antes que las aplicaciones. Comprueba que `GET /api/shoplist/health` devuelve `"supports_list_removal":true` y `"supports_list_details":true`. Los clientes anteriores conservan la sincronización. En un servidor anterior a 1.18, el cliente nuevo conserva las listas sincronizadas y pide actualizar el servidor para poder eliminarlas.

La [migración 1800000016](pb_migrations/README.md) se aplica al arrancar. Las listas existentes conservan sus propietarios. Al salir el propietario de una lista, pasa a otro administrador si lo hay. Si solo quedan invitados, sus enlaces siguen funcionando y el siguiente administrador que acepte una invitación pasa a ser propietario. **Borrar para todos** elimina los productos, el historial y los enlaces de la lista. Para volver a una versión anterior, recupera el volumen de la copia previa a la actualización.

### Sincronización incremental en 1.14

Actualiza primero el servidor y comprueba que la respuesta de salud incluya `"supports_delta_sync":true`. La migración `1800000015_list_sync` crea un índice privado de cambios en SQLite. Cada lista conserva las últimas 256 entradas. Incluye cambios hechos por clientes anteriores y enlaces públicos. Los cursores caducados provocan una lectura completa.

La web y Android hacen una lectura inicial por lista y después usan `GET /api/shoplist/lists/{id}/sync?since=<cursor>` con autenticación. El canal SSE necesita que el proxy entregue los eventos sin almacenarlos en un búfer. Si el canal falla, la app sigue consultando los cambios por HTTP. Con un servidor 1.13 los clientes siguen disponibles mediante lecturas completas.

Al pegar productos nuevos, los clientes agrupan hasta 100 compras y 100 sugerencias en dos peticiones a `/api/batch`. Si se mantiene el límite predeterminado de PocketBase, Haul configura 120 altas por cinco segundos para usuarios autenticados en cada una de las colecciones `shopping_items` y `list_items`. Respeta los límites personalizados. Un servidor con límites inferiores puede aplazar la sincronización de lotes grandes.

Tras perder conexión, los cambios quedan guardados en el dispositivo. Si dos personas editan campos distintos de un producto, la sincronización combina ambos cambios. Si editan el mismo campo, prevalece la última escritura aceptada por el servidor. Una lista que se abre en otro dispositivo necesita una primera conexión.

### Cantidades y catálogo por lista

Actualiza primero el backend y después los clientes web/Android. Al arrancar,
la migración `1800000014_item_quantity_catalog_source` añade a `shopping_items`
los campos opcionales `quantity` (texto, hasta 80 caracteres) y
`catalog_source_id`, `catalog_source_kind`, `catalog_source_category`. Conserva
las compras existentes y no modifica el catálogo global.

Comprueba que `GET /api/shoplist/health` devuelve `supports_quantity: true` antes
de habilitar cantidades en los clientes. Las compras nuevas sin cantidad siguen
usando el valor vacío. Los clientes anteriores pueden seguir leyendo y editando
sus campos habituales: omitir los campos nuevos en una actualización no borra
sus valores. Si un servidor anterior no anuncia compatibilidad, los clientes
nuevos conservan las compras con cantidad pendientes en el dispositivo hasta
actualizar el backend o quitar esa cantidad; no las confirman como sincronizadas.
La respuesta pública de una lista también anuncia
`quantitySupported: true` e incluye la cantidad de cada compra.

Android actualiza Room hasta la versión 6 y conserva las ediciones pendientes al reiniciar. Cierra y vuelve a abrir la PWA para cargar los archivos nuevos. Actualiza la app nativa y la del reloj instalando los APK firmados correspondientes de la [página de versiones](https://github.com/borborborja/haul/releases). Mantén las instalaciones existentes para conservar sus datos.

## Publicar una versión nueva (mantenedor)

1. Sincroniza las versiones de `web/package.json`, `web/package-lock.json`, `web/src/data/version.ts`, los dos módulos de Android, los metadatos y los registros de cambios.
2. Ejecuta las [pruebas locales](../README.md#verify-changes), sube el commit a `main` y comprueba los dos workflows.
3. Etiqueta el commit verificado y publica el tag. Para la versión 1.18.0 se usa `git tag v1.18.0` seguido de `git push origin v1.18.0`.
4. Comprueba que se pueden descargar la imagen `ghcr.io/borborborja/haul:1.18.0` y los dos APK firmados.

## Backup de datos

Usa el contenedor existente para identificar el volumen correcto, incluso si cambiaste el nombre del proyecto o usas un directorio del host. El siguiente ejemplo detiene el servicio brevemente y guarda la copia fuera del repositorio. Revisa el archivo antes de continuar.

```sh
(
  set -eu
  umask 077
  service=$(docker compose -f compose.production.yml ps -q shoplist)
  test -n "$service"
  backup="$HOME/haul-pb_data-$(date +%Y%m%d-%H%M%S).tar.gz"
  docker pull alpine:3.25.1
  docker compose -f compose.production.yml stop shoplist
  trap 'docker compose -f compose.production.yml start shoplist' EXIT
  docker run --rm --volumes-from "$service:ro" alpine:3.25.1 tar czf - -C /pb_data . > "$backup"
  tar tzf "$backup" | grep -Fx './data.db'
  echo "$backup"
)
```

Guarda la copia en un lugar privado. Para comprobarla, restaura el archivo en un volumen vacío y arranca una instancia de pruebas. Si necesitas volver a una versión anterior, usa una copia compatible con esa versión.

## Bring connector (opcional)

El servicio `bring-connector` está bajo el profile `bring` y su imagen **no se
publica en Docker Hub** (no hay workflow para ella). Si la necesitas, constrúyela
en local con `docker compose -f docker-compose.yml --profile bring up -d --build`
desde el repo.
