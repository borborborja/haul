# Haul — single image: builds the web frontend, the Go/PocketBase backend,
# and serves the SPA from the backend. Build context = repo root.
# Compile assets and run tests on the builder, even for an ARM64 target.
FROM --platform=$BUILDPLATFORM docker.io/library/node:24.24.0-alpine3.25 AS frontend
WORKDIR /src/web
COPY web/package*.json ./
RUN npm ci
COPY web/ ./
RUN npm test && npm run build

FROM --platform=$BUILDPLATFORM docker.io/library/golang:1.26.12-alpine3.25 AS backend
WORKDIR /src
# PocketBase uses modernc.org/sqlite. Cross-compile its pure Go driver.
ENV CGO_ENABLED=0
COPY backend/go.mod backend/go.sum ./
RUN go mod download
COPY backend/*.go ./
COPY backend/migrations ./migrations
RUN go test ./...
ARG TARGETARCH
RUN GOARCH="${TARGETARCH:-$(go env GOARCH)}" go build -trimpath -ldflags="-s -w" -o /out/shoplist .

FROM docker.io/library/alpine:3.25.1
RUN apk add --no-cache ca-certificates tzdata su-exec \
    && addgroup -S shoplist \
    && adduser -S -G shoplist -h /app shoplist \
    && mkdir -p /app/pb_public /pb_data \
    && chown -R shoplist:shoplist /app /pb_data
WORKDIR /app
COPY --from=backend /out/shoplist /app/shoplist
COPY --from=frontend /src/web/dist /app/pb_public
COPY backend/docker-entrypoint.sh /app/docker-entrypoint.sh
RUN chmod +x /app/docker-entrypoint.sh
VOLUME ["/pb_data"]
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 CMD wget -qO- http://127.0.0.1:8090/api/shoplist/health >/dev/null || exit 1
ENTRYPOINT ["/app/docker-entrypoint.sh"]
CMD ["serve", "--http=0.0.0.0:8090", "--dir=/pb_data"]
