# Changelog - Uh No Habia

## v1.13.0
- "Cerca tuyo" (desde el Tour): precios de góndola de la lista en las sucursales cercanas, con datos de
  SEPA / Precios Claros. Pide la ubicación en el momento (no se guarda; se redondea a ~100 m antes de
  consultar). Radio de 2, 5 o 10 km, hasta 3 sucursales por cadena, total por sucursal con cuántos productos
  tiene, detalle y "Cómo llegar". Coto y Carrefour no informan a SEPA.
- Precios Claros bloquea las IP de Koyeb (403 de CloudFront), así que el teléfono consulta SEPA directo
  (sucursales, búsquedas y precios por sucursal) y el backend solo elige envases y suma:
  `POST /catalog/cerca/elegir` y `POST /catalog/cerca/totales` (`api/cerca.py`). Misma elección de envase que
  el Tour (tamaño habitual según cuántas sucursales lo venden, sin variantes que no se pidieron) y, si una
  sucursal no tiene ese tamaño, cuenta el equivalente. La ubicación no pasa por el servidor.
  `POST /catalog/cerca` (todo en el servidor) queda para cuando SEPA responda desde ahí; si no, da 502.
- La ubicación se pide a todos los proveedores a la vez (fused, red y GPS) y gana el primero.
- Arreglo: si la sesión se cortaba sola (cuenta borrada o deshabilitada desde el servidor) y entraba otro
  usuario, veía las listas locales del anterior. Ahora, al entrar un usuario distinto se borran los datos
  locales, los cambios pendientes de sincronizar y las preferencias de la cuenta anterior.
- Nuevas cadenas de AMBA en el catálogo: Vea y Josimar (tiendas VTEX, en el scraper, el verificador y la
  búsqueda en tiempo real). La app las lista sola desde el servidor.

## v1.12.1
- Aviso de precios viejos por cadena: `/catalog/status` devuelve `cadenas` (horas desde la última actualización
  de cada una). Si una cadena pasa 36 h sin actualizarse, inicio, Precios y Tour lo avisan en rojo y su tarjeta
  del Tour dice "Precios de hace X días: su web no se pudo actualizar".
- Scraper: saltea una cadena tras 3 búsquedas seguidas fallidas (antes esperaba ~75 min de timeouts) y la
  corrida solo falla (email de GitHub) si una cadena lleva más de 48 h sin precios nuevos.

## v1.12.0
- Búsqueda de productos (Tour y backend): elige el tamaño habitual más barato por litro/kilo (leche de 1 L,
  no el sachet de 200 ml); sin importar tildes; palabra entera primero; descarta variantes y cosas que no son
  comida ("aceite" para motores, "Sin Azúcar", huevo de Pascua). Si un súper no tiene el producto, queda faltante.
- "Eliminar cuenta" en Ajustes (requisito de Google Play): `DELETE /account` borra los datos en Firestore,
  desvincula Alexa y elimina el usuario; las listas compartidas siguen para los demás.
- Productos frecuentes, voz e importación clasifican también lo que había quedado en "Otros" / 📦.
- Borrar una lista borra también sus productos en la nube (quedaban huérfanos).
- APIs al día sin avisos de deprecación: `OutlinedSecureTextField` para contraseñas, `SwipeToDismissBox` con
  `onDismiss`, `rememberBottomSheetState`, widget con `RemoteCollectionItems` (Android 12+), FCM sin `onNewToken`.
- Se quita el cliente de "Optimizar" (ya no se usaba) y restos de Afinidad.
- Textos: "Las contraseñas no coinciden.", "ícono", nombre de la app "Uh No Había".

## v1.11.0
- "Mis bancos y promos": una sola pantalla (inicio y Ajustes) con tus promos propias y "La tengo" en las
  de los súper, con búsqueda y "marcar todas" por banco. La usan el Tour, Precios y el comparador manual.
- Migración automática: Tarjetas y Afinidad pasan a promos propias (con vencimiento) y los Medios de pago
  elegidos marcan "La tengo" en las promos de esos bancos. Se quitan esas tres pantallas.
- "Optimizar precios" se integra al Tour: nuevo "¿Qué día conviene?" que compara toda la semana.
- Auditoría de coherencia: cerrar sesión cierra de verdad; cambiar el tema no te devuelve a Listas;
  barras del sistema legibles con AMOLED/Gris + noche automática; lista abierta desde Buscar con título;
  importar une repetidos; categoría y emoji automáticos al cargar a mano o por voz; cantidades con
  decimales; "null" fuera de Promos banco; errores de login en castellano; tildes en toda la app.
- Escáner: botón para buscar los precios del producto escaneado.
- Backend: sin medios de pago no se aplican promos; el ranking prioriza la cadena que tiene todo;
  días de promo sin importar tildes ni plural; búsqueda por palabra completa, singular y sin variantes.

## v1.10.0
- Historial de precios: tocar un producto en Precios muestra su evolucion de los ultimos 6 meses.
- Alertas de precio: "Avisarme cuando baje" y pantalla "Alertas de precio"; un worker revisa cada 6 horas
  y notifica bajas de al menos 3% y $50.
- Marca de suba/baja del ultimo mes en cada producto del catalogo.
- "Precios actualizados hace X horas" en inicio, Precios y Tour; en rojo si pasan mas de 36 horas.
- Backend: tabla `precio_historial` (una fila por cambio, 365 dias), `/catalog/historial`, `/catalog/precios`
  y `edadHoras` en `/catalog/status`. El scraper prueba la conexion a la base antes de empezar.
- Tests de Room con Robolectric: DAOs del sync offline, alertas y migracion 8 -> 10 (esta ultima corre en el CI).

## v1.9.0
- AGP 9.5 (Kotlin integrado), Gradle 9.9, Kotlin 2.4, KSP 2.3, compileSdk 37.2 (targetSdk 36).
- Librerias al dia: Compose BOM 2026.12, Room 2.8 (codigo Kotlin), Hilt 2.61, Firebase BoM 35, OkHttp 5, WorkManager 2.12, Kotest 6.
- Saco ML Kit embebido (no se usaba; el escaner es el de Play Services): APK de 20 a 12 MB.
- Perfil de compilacion para el codigo de la app (arranque y scroll mas fluidos).

## v1.8.9
- Listas compartidas en vivo (listener de Firestore mientras la lista está abierta).
- Borrados y tildes sin conexión ya no se pierden ni reaparecen; el widget también sincroniza.
- Montos con formato argentino en todas las pantallas; contadores de lista siempre al día.
- targetSdk 36 (requisito de Play), AGP 8.13 / Gradle 8.14; APK de 32 a 20 MB.

## v1.8.8
- Promos de DIA leídas automáticamente de su web (incluye Naranja X los martes, por plan).
- Promos propias con "un solo tope para todos los súper" (tope compartido); el tour lo reparte.

## v1.8.7
- El tour usa solo promos propias o marcadas "La tengo"; las demás quedan ocultas tras un botón.
- Botón "Cargar mi promo" cuando no hay promo propia para el día.

## v1.8.6
- Tour: elegir los súper con promo del día y ver cómo pagar en cada uno.

## v1.8.5
- Tour de compras: repartir la lista entre varios súper con estimado de gasto por súper.

## v1.8.4
- Compartir listas arreglado (por email y por enlace).

## v1.8.3
- Alexa usa la última lista modificada si no se le indica cuál.

## v1.8.2
- Eliminar/renombrar listas desde el menú. Alexa: "mi súper" y elección de lista.

## v1.8.1
- Alexa mejorada y fix de sincronización de productos agregados por voz.

## v1.8.0
- Importar lista con categoría, emoji y cantidad automáticos.

## v1.7.x
- 1.7.9: modo oscuro automático + limpieza de navegación.
- 1.7.8: escáner en vivo, reconexión del comparador manual y afinidad.
- 1.7.7: fixes de lógica, sync, UI y seguridad.
- 1.7.6: login/registro renovados, iconos nuevos en comparador y catálogo.
- 1.7.5: rediseño (barra inferior, accesos rápidos) + fecha de actualización de precios.
- 1.7.0–1.7.3: rediseño completo, tema naranja, emojis en toda la app, logo nuevo.

## v1.3.0 – v1.6.0
- 1.6.0: optimizaciones de rendimiento.
- 1.5.x: rediseño de Ajustes, caché persistente de imágenes, fixes del tema Moderno.
- 1.4.x: tema Moderno con imágenes de productos, rediseño de Apariencia y Preferencias, OTA.
- 1.3.0: rediseño UI principal y detalle, tema Fresh.

## v1.2.0 (14 Abril 2026)

### Limpieza y optimizacion
- Eliminados archivos muertos: SmartAnalysisScreen, SmartListAnalyzer
- Removidas 3 dependencias no usadas: firebase-functions, play-services-location, splashscreen
- Limpiado version catalog (4 entries huerfanas removidas)
- Agregadas reglas de ProGuard para Firebase, Room, OkHttp, ML Kit, Hilt, Compose
- Removidos imports muertos en ShoppingListDetailScreen y ShoppingListsScreen
- Removida ruta SmartAnalysis (feature no utilizada)

### Nuevas funcionalidades
- Importar lista desde texto: pegar lista de WhatsApp y crear productos automaticamente
- Ahorro acumulado: muestra "Este mes ahorraste X" en resultados de optimizacion
- Registro automatico de ahorros en cada optimizacion (tabla savings_history)
- Sincronizacion de categorias personalizadas entre dispositivos via Firebase
- Modo "en el super": vista simplificada con checkboxes grandes y barra de progreso
- Duplicar lista: copiar una lista existente como template
- Productos sugeridos en lista vacia basados en historial de uso

### Advertencias de exclusividad en optimizacion
- Deteccion de productos no disponibles en la cadena recomendada
- Card de alerta con boton "Volver a cambiar marcas"
- Indicador "Solo en X" en la seleccion de marca

## v1.1.0 (Abril 2026)

### Widget de escritorio
- Arreglado: el widget no mostraba productos (usaba una DB diferente a la app)
- Actividad de configuracion para elegir que lista mostrar
- Contador de productos pendientes/total en el titulo
- Checkmarks visuales por producto

### Rediseno de pantalla principal
- Header con degradado y saludo dinamico
- Fila de acciones rapidas adaptable a cualquier resolucion
- Cards de listas con avatares con gradiente y tags de estado
- Status bar transparente integrada con el degradado

### Emoji y personalizacion de listas
- Selector de emoji al crear lista (24 iconos)
- El emoji elegido se muestra en el avatar
- Campo de color por lista

### Pantalla de detalle de lista
- Swipe-to-dismiss para marcar/eliminar
- Barra de progreso de compras
- Pull-to-refresh
- Haptic feedback
- Chips de categoria con colores distintivos

### Optimizador de compras
- Mejor dia para comprar segun promos bancarias
- Comparacion de costos por dia de la semana
- Ranking de cadenas con ahorro

### Busqueda global
- Buscar productos en todas las listas

### Exportar listas
- Exportar como texto o CSV desde Configuracion

### Backend y sincronizacion
- WorkManager: sync periodico cada 30 min en background
- Firebase Cloud Messaging registrado
- Historial de precios: tabla local para trackear cambios

### Dependencias actualizadas
- Kotlin 2.0.21 a 2.1.20
- Compose BOM 2024.12.01 a 2025.05.00
- Room 2.6.1 a 2.7.1
- Hilt 2.53.1 a 2.56.2
- Lifecycle 2.8.7 a 2.9.0
- Navigation 2.8.5 a 2.9.0
- Firebase BOM 33.7.0 a 33.12.0
- R8 habilitado para release builds
- Transiciones animadas entre pantallas