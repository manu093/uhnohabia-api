# Uh no había

App Android de listas de compras compartidas con comparador de precios para Argentina, más su backend.

| Carpeta | Qué es |
|---|---|
| `app/` | App Android (Kotlin, Compose, Room, Firebase, Hilt) |
| `main.py` + `api/` | Backend FastAPI (catálogo de precios, optimizador, voz, vinculación de Alexa) |
| `scraper/` | Scraper del catálogo completo; corre en GitHub Actions (`.github/workflows/scraper.yml`, 6 y 20 h) |
| `alexa/`, `assistant/` | Modelos de interacción de Alexa / Google Assistant |
| `version.json` | **Versión única** de la app: la lee Gradle y el endpoint `/app/version` |

## Backend

```bash
python -m venv .venv
.venv/Scripts/pip install -r requirements-dev.txt   # en Linux/mac: .venv/bin/pip
.venv/Scripts/python -m pytest
.venv/Scripts/uvicorn main:app --reload
```

### Variables de entorno

| Variable | Obligatoria | Uso |
|---|---|---|
| `DATABASE_URL` | sí (catálogo) | Postgres (Neon) |
| `FIREBASE_SERVICE_ACCOUNT` | sí (voz/Alexa) | JSON de la service account |
| `SCRAPER_KEY` | para `/catalog/scrape` e `/catalog/import_products` | Se envía en el header `X-Api-Key`. Sin la variable, esos endpoints devuelven 503 |
| `ADMIN_KEY` | para `/auth/admin-reset` | Header `X-Admin-Key`. Sin la variable, el endpoint está deshabilitado |
| `GOOGLE_VOICE_KEY` | para `/voice/google` | Header `X-Voice-Key` configurado en Dialogflow. Sin la variable, deshabilitado |
| `ENABLE_INTERNAL_SCRAPER` | no (`true`) | Poné `false` si ya corre el cron de `scraper/` |
| `SCRAPER_MIN_HOURS_BETWEEN_RUNS` | no (`20`) | No re-scrapear al reiniciar si la última corrida es reciente |

> Los secretos **no tienen valor por defecto**: usá valores largos y aleatorios
> (`python -c "import secrets; print(secrets.token_urlsafe(32))"`).

## Android

Requiere `app/google-services.json` y, para release, `keystore.properties` (ninguno se versiona).
Para compilar usá JDK 21 (AGP 9.5, Gradle 9.9). La URL del backend se puede cambiar con `-PapiBaseUrl=https://...`.

## Funcionalidades principales

- **Listas compartidas** (Firestore): por email o por enlace (`/share/lists/{id}/link`).
- **Importar lista** desde texto: categoría, emoji y cantidad automáticos.
- **Mis bancos y promos**: un solo lugar para las promos propias (`OwnPromosStore`) y las del sistema
  marcadas "La tengo" (`ActivePromosStore`). Lo leen el Tour, Precios y el comparador manual.
  `PromoMigration` pasa una vez las Tarjetas, Afinidad y Medios de pago de versiones anteriores.
- **Comparador manual** con tus precios cargados por súper; aplica la mejor promo del día con su tope.
- **Cerca tuyo** (`api/cerca.py`, `POST /catalog/cerca/elegir` y `/catalog/cerca/totales`): precios de góndola
  de la lista en las sucursales cercanas (SEPA / Precios Claros). El teléfono consulta SEPA directo porque
  bloquea las IP de Koyeb; el backend elige envases y suma. Coto y Carrefour no informan a SEPA.
- **Tour de compras** (`api/tour.py`, `POST /catalog/tour`): reparte la lista entre varios súper
  para aprovechar los topes de reintegro. Búsqueda local sobre subconjuntos de cadenas; los topes
  por súper son cóncavos y los **topes compartidos** (un solo tope para todas las cadenas, ej.
  Naranja X semanal) se reparten sobre el plan completo.
  - En el tour solo se usan las promos propias del usuario y las del sistema marcadas "La tengo".
  - "¿Qué día conviene?" calcula el tour para los 7 días en paralelo.
  - `POST /catalog/optimizar` (`api/optimizer.py`) sigue en el backend para versiones viejas de la app.
- **Eliminar cuenta** (Ajustes → Cuenta): `DELETE /account` (`api/account.py`) con el ID token de Firebase.
- **Alexa** (`alexa/`, `api/routers/voice.py`): agregar productos por voz; si no se dice la lista,
  usa la última modificada.

### Promos del sistema

Tabla `promos_bancarias` (columnas `clave` única y `fuente`):
- `semilla`: carga inicial manual (`PROMOS_SEMILLA`).
- `dia_web`: leídas de la página de medios de pago de DIA (`api/promo_sources.py`), al arrancar y
  todos los días 07:30 (`refresh_web_promos`). Reemplazan a las de semilla de esa cadena.
- Coto, Changomas y Naranja X renderizan con JS y no se pueden leer así: esas promos el usuario
  las carga como propias desde el tour.

## Precios: scraper y verificación

- `scraper/load_full_catalog.py` recorre el catálogo completo (VTEX: DIA, Jumbo, Disco, Carrefour,
  Changomas; Coto por su buscador en `www.coto.com.ar`). Corre en GitHub Actions dos veces por día
  con el secreto `DATABASE_URL`; también se puede lanzar a mano (Actions → Actualizar precios → Run).
  Si una cadena trae menos de 300 productos se conserva su catálogo anterior y la corrida falla.
- `scripts/verificar_precios.py` toma una muestra por cadena y compara con el precio que muestra hoy
  cada web (sin credenciales). Corre después de cada scrapeo; el reporte queda en el resumen del job.
- Historial: cada scrapeo agrega una fila en `precio_historial` solo para los productos cuyo precio
  cambió (se guardan 365 días). La API lo expone en `/catalog/historial?id=` y `/catalog/precios?ids=`
  (este último lo usa la app para las alertas de precio, que se revisan en el teléfono cada 6 horas).

## Deploy (Koyeb)

App `colonial-albertine`, servicio `uhnohabia-api`, plan gratis. Se construye con el `Dockerfile`
desde el repo `manu093/uhnohabia-api` (rama `main`); cada push a `main` despliega solo.
Las variables de entorno se cargan en el panel de Koyeb (nunca en el repo).

```bash
koyeb service list
koyeb deployment list
koyeb service logs colonial-albertine/uhnohabia-api -t runtime   # o -t build
koyeb service redeploy colonial-albertine/uhnohabia-api
```

Plan gratis: la instancia se duerme sin tráfico (el primer pedido tarda) y los redeploys pueden
quedar en cola un rato. Si todo da 404 / "no se pudo conectar", revisar `koyeb deployment list`:
un deploy en `ERROR` (ej. "Hypervisor was unable to start instances") se arregla con un redeploy.

## Publicar una versión (OTA)

1. Editá solo `version.json` (versionCode +1, versionName, releaseNotes).
2. `./gradlew testDebugUnitTest lintRelease assembleRelease` (JDK 21; AGP 9.5 + Gradle 9.9, compileSdk 37.2 instalado en el SDK).
3. Verificá la firma: `apksigner verify --print-certs app/build/outputs/apk/release/*.apk`
   (SHA-256 `62a0c3bf…c40db0`; si cambia, la actualización OTA no instala).
4. Commit + push a `main` (el backend toma el nuevo `version.json`).
5. `gh release create vX.Y.Z UhNoHabia.apk --target main`.
6. Comprobá que `/app/version` devuelve la versión nueva y que su `apkUrl` responde 200.
