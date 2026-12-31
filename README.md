<div align="center">

<img src="assets/logo.svg" width="84" alt="Haul logo" />

# Haul

**Shopping in motion · La compra, en moviment · La compra, en movimiento**

[![Release](https://img.shields.io/github/v/release/borborborja/haul)](https://github.com/borborborja/haul/releases)
[![Docker](https://github.com/borborborja/haul/actions/workflows/docker.yml/badge.svg)](https://github.com/borborborja/haul/actions/workflows/docker.yml)
[![Android APK](https://github.com/borborborja/haul/actions/workflows/android.yml/badge.svg)](https://github.com/borborborja/haul/actions/workflows/android.yml)

<img src="assets/feature-en.png" width="820" alt="Haul — collaborative shopping list" />

**English** · [Català](#-català) · [Castellano](#-castellano)

</div>

---

## 🇬🇧 English

**A collaborative grocery list that syncs in real time with anyone. Free, open-source, self-hosted.**

Haul is one product across three clients sharing a single backend: a responsive **web app** (desktop + mobile, installable as a PWA), a **native Android app**, and a **Go + PocketBase** server with real-time sync.

### Features
- **Plan & Shop modes** — organise by category, then check items off with a live progress ring.
- **Quick add** — type `2 kg apples # green` or paste up to 100 lines. Review categories, skip duplicates and undo the whole paste.
- **Share and sync** — for a local list, choose **Share → Turn on sync** and confirm the server and account. The list starts private. Invite people, share a code or QR, or create a public link with chosen permissions. Joining another list keeps your previous one.
- **Connection status** — see what is waiting to sync. After the first snapshot, Haul requests only changes. If a device checks off milk offline and someone changes its note, both edits survive reconnection.
- **Multiple lists** — new lists start on your device. On the web, the first list syncs automatically when you name it or add a product. Choose **Keep it in this browser only** before that first edit to keep it local.
- **Manage lists** — tap the list title, then the pencil to change its name or emoji. Remove a shared list from your account across devices, or select **Delete for everyone** as an administrator. Other members keep their copy unless you select that option. Removing synced lists requires Haul server 1.18 or later.
- **Offline-first** — works without signal; changes sync when you reconnect.
- **Views** — list, compact and grid; **auto-clean** of bought items.
- **Light & Dark** themes, **15 languages** (EN, ES, CA, ZH, HI, AR, PT, BN, RU, JA, DE, FR, KO, IT, TR).
- **Product labels** — turn off **Show who added each item** under **Settings → Other → View options**. You still see who bought it. This preference stays on this device or browser.
- **Shop without opening Haul** — add **Haul · Shop** on Android or the **Haul** tile on Wear OS. Tap a product to check it off. Tap the count to see what you bought and undo a purchase. When following the active list, tap its name to switch lists on both devices.
- **Wear OS** — install both APKs from the [same release](https://github.com/borborborja/haul/releases/latest). **Change list** switches both devices. Under **List display**, choose compact rows, notes, A–Z order and where to show bought items. These settings stay on the watch. Browse saved copies offline.

### Get it
- **Web / PWA:** run the Docker image (below) and open it in the browser → *Add to Home Screen* to install.
- **Android:** download the APK from the [latest release](https://github.com/borborborja/haul/releases/latest).
- **Docker (x86-64 / ARM64)** · `docker run -p 8090:8090 -v haul_data:/pb_data ghcr.io/borborborja/haul:latest`

### Screenshots

<p align="center">
  <img src="assets/store/en-1.png" width="240" alt="Plan without effort" />
  <img src="assets/store/en-2.png" width="240" alt="Shop with intent" />
  <img src="assets/store/en-3.png" width="240" alt="Shop together" />
</p>

---

## 🇨🇦 Català

<div align="center"><img src="assets/feature-ca.png" width="820" alt="Haul — llista de la compra col·laborativa" /></div>

**Llista col·laborativa en temps real. Planifica, compra i sincronitza amb qui vulguis. Gratis i de codi obert.**

Haul és un sol producte amb tres clients que comparteixen un backend: una **app web** responsive (escriptori + mòbil, instal·lable com a PWA), una **app nativa d'Android** i un servidor **Go + PocketBase** amb sincronització en temps real.

### Funcions
- **Modes Planificar i Comprar** — organitza per categories i marca els productes amb un anell de progrés en viu.
- **Afegit ràpid** — escriu `2 kg de pomes # verdes` o enganxa fins a 100 línies. Revisa les categories, omet duplicats i desfés el lot amb un toc.
- **Comparteix i sincronitza** — si la llista és local, toca **Comparteix → Activa la sincronització** i confirma el servidor i el compte. La llista és privada fins que la comparteixis. Pots convidar persones, enviar un codi o un QR o crear un enllaç públic amb els permisos que triïs. Quan t’uneixes a una altra llista, conserves l’anterior.
- **Estat de la connexió** — consulta els canvis pendents. Després de la primera lectura, Haul només demana els canvis. Si marques la llet sense connexió i algú en canvia la nota, totes dues edicions es conserven quan tornes a tenir xarxa.
- **Múltiples llistes** — les llistes noves comencen en local. Al web, la primera llista se sincronitza automàticament quan hi poses nom o hi afegeixes un producte. Si la vols mantenir en local, abans toca **Desa-la només en aquest navegador**.
- **Gestiona les llistes** — toca el títol i després el llapis per canviar el nom o l’emoji. Si treus una llista del compte, desapareix dels teus dispositius i els altres membres la continuen veient. Si ets administrador, també pots triar **Esborra per a tothom**. Per eliminar llistes sincronitzades cal el servidor Haul 1.18 o posterior.
- **Offline-first** — funciona sense cobertura; els canvis se sincronitzen en reconnectar.
- **Vistes** — llista, compacta i graella; **autoneteja** dels productes comprats.
- Temes **Clar i Fosc**, **15 idiomes** (EN, ES, CA, ZH, HI, AR, PT, BN, RU, JA, DE, FR, KO, IT, TR).
- **Autoria dels productes** — a **Ajustos → Altres → Opcions de vista**, desactiva **Mostra qui ha afegit cada producte**. Continuaràs veient qui l’ha comprat. L’opció es desa a cada dispositiu o navegador.
- **Compra sense obrir Haul** — afegeix el giny **Haul · Compra** a Android o la fitxa de **Haul** a Wear OS. Toca un producte per marcar-lo i el comptador per consultar els comprats i desfer una compra. Si segueixes la llista activa, toca’n el nom per canviar-la als dos dispositius.
- **Wear OS** — instal·la els dos APK de la [mateixa versió](https://github.com/borborborja/haul/releases/latest). Toca **Canvia de llista** per obrir la llista que triïs als dos dispositius. A **Opcions de vista** pots triar la vista compacta, les notes, l’ordre alfabètic i on mostrar els comprats. Aquests ajustos es desen al rellotge. Sense connexió, pots consultar les còpies desades.

<p align="center">
  <img src="assets/list-emoji-ca.png" width="230" alt="Canvi de nom i d’emoji d’una llista des d’Android" />
  <img src="assets/list-removal-ca.png" width="230" alt="Confirmació per sortir d’una llista o esborrar-la per a tothom" />
</p>

### Com obtenir-lo
- **Web / PWA:** executa la imatge Docker (a sota) i obre-la al navegador → *Afegir a la pantalla d'inici* per instal·lar-la.
- **Android:** descarrega l'APK des de l'[última versió](https://github.com/borborborja/haul/releases/latest).
- **Docker (x86-64 / ARM64)** · `docker run -p 8090:8090 -v haul_data:/pb_data ghcr.io/borborborja/haul:latest`

---

## 🇪🇸 Castellano

<div align="center"><img src="assets/feature-es.png" width="820" alt="Haul — lista de la compra colaborativa" /></div>

**Lista colaborativa en tiempo real. Planifica, compra y sincroniza con quien quieras. Gratis y de código abierto.**

Haul es un único producto con tres clientes que comparten un backend: una **app web** responsive (escritorio + móvil, instalable como PWA), una **app nativa de Android** y un servidor **Go + PocketBase** con sincronización en tiempo real.

### Funciones
- **Modos Planificar y Comprar** — organiza por categorías y marca los productos con un anillo de progreso en vivo.
- **Añadido rápido** — escribe `2 kg de manzanas # verdes` o pega hasta 100 líneas. Revisa las categorías, omite duplicados y deshaz el lote con un toque.
- **Comparte y sincroniza** — si la lista es local, toca **Compartir → Activar la sincronización** y confirma el servidor y la cuenta. La lista será privada hasta que la compartas. Puedes invitar a personas, enviar un código o un QR o crear un enlace público con los permisos que elijas. Al unirte a otra lista conservas la anterior.
- **Estado de la conexión** — consulta los cambios pendientes. Tras la primera lectura, Haul solo solicita los cambios. Si marcas la leche sin conexión y otra persona cambia la nota, ambas ediciones se conservan al recuperar la red.
- **Varias listas** — las listas nuevas empiezan en local. En la web, la primera lista se sincroniza automáticamente cuando le pones nombre o añades un producto. Si prefieres mantenerla en local, antes pulsa **Guardarla solo en este navegador**.
- **Gestiona tus listas** — pulsa el título y después el lápiz para cambiar el nombre o el emoji. Si quitas una lista de tu cuenta, desaparece de tus dispositivos y los demás miembros siguen viéndola. Si eres administrador, también puedes elegir **Borrar para todos**. Para eliminar listas sincronizadas se necesita el servidor Haul 1.18 o posterior.
- **Offline-first** — funciona sin cobertura; los cambios se sincronizan al reconectar.
- **Vistas** — lista, compacta y cuadrícula; **autolimpieza** de lo comprado.
- Temas **Claro y Oscuro**, **15 idiomas** (EN, ES, CA, ZH, HI, AR, PT, BN, RU, JA, DE, FR, KO, IT, TR).
- **Autoría de los productos** — desactiva **Mostrar quién añadió cada producto** en **Ajustes → Otros → Opciones de vista**. Seguirás viendo quién lo compró. La opción se guarda en cada dispositivo o navegador.
- **Compra sin abrir Haul** — añade el widget **Haul · Compra** en Android o la tarjeta de **Haul** en Wear OS. Toca un producto para marcarlo y el contador para consultar los comprados y deshacer una compra. Si sigues la lista activa, toca el nombre para cambiarla en ambos dispositivos.
- **Wear OS** — instala los dos APK de la [misma versión](https://github.com/borborborja/haul/releases/latest). Pulsa **Cambiar de lista** para abrir la lista elegida en ambos dispositivos. En **Opciones de vista** puedes elegir la vista compacta, las notas, el orden alfabético y dónde mostrar los productos comprados. Estos ajustes se guardan en el reloj. Sin conexión, puedes consultar las copias guardadas.

### Cómo obtenerlo
- **Web / PWA:** ejecuta la imagen Docker (abajo) y ábrela en el navegador → *Añadir a pantalla de inicio* para instalarla.
- **Android:** descarga el APK desde la [última versión](https://github.com/borborborja/haul/releases/latest).
- **Docker (x86-64 / ARM64)** · `docker run -p 8090:8090 -v haul_data:/pb_data ghcr.io/borborborja/haul:latest`

---

<div align="center"><img src="assets/banner.png" width="820" alt="Your data. Your rules. Self-host Haul." /></div>

## Monorepo

| Path        | What                                                                 |
|-------------|----------------------------------------------------------------------|
| `web/`      | React + Vite + Tailwind app (responsive desktop + mobile, PWA, Capacitor) |
| `android/`  | Native Kotlin + Jetpack Compose phone app, home-screen widgets and Wear OS companion |
| `backend/`  | Go + PocketBase server (REST + realtime SSE)                          |
| `assets/`   | Brand & store graphics (logo, feature graphics, store screenshots, social squares) |
| `DESIGN.md` | Shared Haul design tokens (fonts, palette, category accents, shapes)  |

## Develop

Use Node.js 24, Go 1.26.4 or newer, JDK 17 and Android SDK 35. Run these commands from the repository root in separate terminals.

```bash
(cd backend && go run . serve)
(cd web && npm ci && npm run dev)
(cd android && ./gradlew :app:assembleDebug :wear:assembleDebug)
```

### Verify changes

```bash
(cd backend && go test ./... && go vet ./...)
(cd web && npm ci && npm run build && npm run lint && npm test)
(cd web && npx playwright install chromium && npm run test:e2e)
(cd android && ./gradlew :app:testDebugUnitTest :wear:testDebugUnitTest :app:lintDebug :wear:lintDebug)
# With an emulator running
(cd android && ./gradlew :app:connectedDebugAndroidTest)
```

The browser tests use the web build, an isolated Go server, a temporary database and separate browser profiles. Set `E2E_CHROMIUM` to an existing Chromium executable to skip the browser download.

### Updating an installation

Back up the volume mounted at `/pb_data`. Update the server first, then reopen the PWA and install the new APKs over the previous signed versions. See [Docker deployment and backup](backend/DEPLOY.md). The server exposes `supports_delta_sync` and `supports_quantity` at `/api/shoplist/health`. Clients can still connect to a 1.13 server using full reads.

## CI / CD

- **Docker** → builds the all-in-one image for Linux AMD64 and ARM64 and pushes to `ghcr.io/borborborja/haul` on `main` and `v*` tags.
- **Android APK** → builds both APKs on `main`, `v*` tags and manual runs. On tags it attaches the signed phone and Wear OS APKs to the GitHub Release (add `KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` secrets).

Cut a release with `git tag vX.Y.Z && git push origin vX.Y.Z` → versioned image and signed Android release. The Git tag uses `vX.Y.Z` and the Docker image tag uses `X.Y.Z`.
