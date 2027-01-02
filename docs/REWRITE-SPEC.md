# InstaRush v0.2.0 — Especificación congelada y decisiones de la reescritura

Documento vivo de la reescritura total. La especificación funcional completa
(38 conductas) vive en el plan «InstaRush — Reescritura total desde cero» §2.3
y §2.4; el snapshot restaurable de v0.2.0 está fuera de este árbol en
`instarush-snapshot-v0.2.0-20261212` (no borrar hasta cutover confirmado).

## Toolchain fijado (Fase 0, verificado contra Maven el 2026-12-12)

| Componente | Versión |
|---|---|
| Gradle Wrapper | 9.3.1 (el probado con AGP 9.1.0; wrapper regenerado/copiado byte a byte de la misma versión) |
| Android Gradle Plugin | 9.1.0 |
| Kotlin | 2.4.21 |
| Compose BOM | 2026.02.01 (ajuste Fase 1, ver abajo) |
| AndroidX WebKit | 1.18.0 |
| OkHttp / MockWebServer | 5.3.2 (ajuste Fase 1) |
| Core KT-X | 1.17.0 (ajuste Fase 1) |
| Activity Compose | 1.12.2 (ajuste Fase 1) |
| Lifecycle | 2.9.4 (ajuste Fase 1) |
| Coroutines | 1.10.2 (ajuste Fase 1) |
| compileSdk / targetSdk / minSdk | 36 / 36 / 29 |
| JVM target | 17 (JDK de build en esta máquina: 21) |

Ajustes si una combinación no resuelve: bajar un escalón estable dentro de la
misma línea (nunca alpha/beta/rc) y anotarlo aquí.

**Ajuste Fase 1 (aplicado y verificado compilando):** las últimas estables
core 1.19.1, okhttp-android 5.5.1, coroutines-android 1.11.0 y Compose 1.12+
exigen compileSdk 37; esta máquina solo dispone de plataformas hasta
android-36 (sdkmanager no publica android-37) y AGP 9.1.0 recomienda máx. 36.
Se fijó el conjunto estable compatible con SDK 36 indicado en la tabla
(BOM 2026.02.01 pasa `checkDebugAarMetadata`; WebKit 1.18.0 también compila
vs 36). Además AGP 9 integra Kotlin (plugin `kotlin-android` retirado en
módulos Android) y, al no haber JDK 17 instalado, `:domain` usa toolchain
JDK 21 con bytecode JVM 17.

## Decisiones por defecto adoptadas

- Kotlin puro en `:domain` (sin Android), Compose Material 3 en `:app`, WebView/OkHttp/MediaStore en `:platform`. Manual DI (composition root), sin Hilt.
- El tema Compose usa Space Grotesk incluida en el APK y conserva los tamaños y pesos de Material 3. El sitio de Instagram en el WebView conserva sus propias fuentes.
- Mismo applicationId `com.instarush.android`. Decisión del propietario: la primera release del repo es la `v0.2.0` (por debajo de 1.0.0); el bump sobre `main` fijará `versionCode 2000`, por encima del 2 de la v0.2.0 externa a la que sucede (en `dev` queda el placeholder `3` con `1.0.0` hasta ese bump). El build type `debug` añade `applicationIdSuffix = ".debug"` y `versionNameSuffix = "-debug"`, con etiqueta «InstaRush Debug» en `app/src/debug/res/values/strings.xml`, para convivir con la release en el mismo dispositivo (datos y sesión WebView separados por app; el álbum `DCIM/InstaRush` vía MediaStore es compartido). `release` y `benchmark` no llevan sufijo.
- Sin persistencia fría del último enlace (solo SavedState/proceso), igual que v0.2.0.
- DownloadManager desacoplado de la Activity desde el diseño. Foreground service: **NO en el primer corte (decisión cerrada en el Step 6)**: el DownloadManager vive en un scope de aplicación y sobrevive a la rotación y a salir de la pantalla de navegador (verificado con test), pero la muerte del proceso cancela la descarga en curso, sin reanudación. Si el producto confirma después la necesidad de descargar con la app en segundo plano, el servicio `mediaProcessing` observará el mismo `DownloadPort.state` sin reescribir la descarga. Sin persistencia fría del último enlace (solo SavedStateHandle/proceso): no se adopta DataStore.
- Sin Room, Retrofit, Navigation Compose, Coil ni WorkManager en el primer corte.
- Detector TypeScript compilado con esbuild a assets; el bundle generado se versiona y se regenera con `npm run build` en `platform/detector-ts`.
- El navegador usa una sola fila superior para el enlace y **Ajustes**, y una inferior para **Detectar archivo** y las acciones disponibles. Cuando ya hay una página de Instagram, **Atrás** y **Recargar** aparecen entre el enlace y el engranaje; **Atrás** solo se habilita cuando la WebView tiene historial. La WebView ocupa el ancho y el alto restantes sin márgenes propios. **Ajustes** se abre desde Inicio y el navegador, reúne las acciones de cuenta e historial y mantiene la WebView montada al volver. Al final, **Acerca de** muestra la versión instalada y los enlaces al repositorio, la última release y la creación de un issue.
- En Inicio y en el navegador, el campo de enlace se envía desde el teclado (Ir o Intro); no tiene botón de envío en la barra.
- Vista ordenador: el interruptor **Ajustes → Vista de ordenador** alterna el user-agent de escritorio (conserva la versión de Chrome instalada, sin tokens Android/`wv`/`Mobile`) junto con viewport ancho/overview en el WebView, recarga la página actual y se reaplica tras rotación. No cambia la política de navegación/cookies ni el detector. Vuelve a móvil al borrar la sesión local. Pensada para cuando el flujo móvil de login de Instagram no carga en el WebView. Los eventos `nav.*` de depuración (solo en builds debug) registran esquema+host+categoría inicial de la ruta, nunca el path completo, la query ni credenciales.
- **Detectar archivo** también está disponible en Inicio de Instagram. Para vídeos sin enlace directo, el registro pasivo puede resolver el MP4 o las pistas compatibles si identifica el reproductor por ID o póster único. Los enlaces individuales `/reel/<código>/` y `/<perfil>/reel/<código>/` admiten además la coincidencia exacta por código de la publicación si solo hay un reproductor en el área de detección, no hay un diálogo visible y los metadatos no indican un carrusel ni contradicen la coincidencia. La resolución por ID numérico de la ruta se reserva para stories individuales. En builds debug, `detect.viewport` registra geometría y contadores del detector al pulsar **Detectar archivo**, sin incluir URLs ni texto de Instagram.
- En Inicio, si el vídeo visible no se puede resolver por ID ni por póster, el detector busca un código exacto en el enlace de la fecha de su propia publicación. En una publicación individual, exige un único reproductor, enlaces de fecha que señalen el mismo código y una única coincidencia compatible en el registro.
- Al abrir una story desde Inicio, Instagram puede mantener la ruta `/stories/<perfil>/` sin el ID del elemento. Para un único vídeo visible, el detector cruza el segmento activo del visor con una lista ordenada de stories ya cargada para ese mismo perfil. La lista debe coincidir en cantidad con los segmentos e identificar el vídeo sin ambigüedad.
- En una destacada, el ID de la ruta identifica la colección. Cuando falta el ID del vídeo o un póster inequívoco, se cruzan las listas ordenadas con el indicador del visor y se exige un único vídeo visible. Los datos que identifican la colección mediante `highlight:<id>` pueden haberse precargado antes de abrirla. Una lista vinculada a la colección permite resolver su único elemento si el visor confirma un solo segmento, o usar un marcador activo explícito con la barra todavía vacía si la lista y el visor tienen la misma cantidad de elementos. Instagram también dibuja el segmento activo desplazando horizontalmente un relleno de ancho completo dentro de una barra que lo recorta; se reconoce ese relleno aunque esté totalmente oculto al comenzar el vídeo. Con un segmento activo identificado por el relleno se admite además un prefijo cargado inequívoco de al menos dos elementos, si contiene el índice activo. Los builds debug añaden a `detect.viewport` el tipo elegido, el resultado de búsqueda y, cuando se conocen, el número de segmentos y el índice activo. No se registran identificadores ni URLs.
- En los carruseles de Inicio con una lista `carousel_media` ya cargada, el enlace de fecha identifica la publicación y se necesita además que la posición del vídeo en la lista visible coincida con el indicador activo de Instagram. Las cantidades de elementos, indicadores y metadatos deben coincidir; si hay conflicto, no se ofrece otro archivo.
- En un carrusel abierto como publicación (`/p/<código>/`), el enlace de fecha del reproductor debe identificar el mismo código, con o sin prefijo de perfil. Como el visor móvil solo monta las diapositivas cercanas, se cruza `img_index` (el primer elemento si falta) con el desplazamiento absoluto de la diapositiva, y se comprueba que esté alineada con el contenedor que recorta el carrusel horizontalmente antes de usar la lista `carousel_media` ya cargada.
- Visor de stories y destacadas: si WebView calcula a cero el alto del contenedor fijo de Instagram (`100dvh`) y deja el contenido centrado fuera de la pantalla, el bootstrap le aplica el `innerHeight` de la WebView. Solo corrige ese patrón de colapso; reajusta al redimensionar, y al salir del visor retira su propio cambio de altura. El ajuste no desplaza la página ni modifica el zoom o el foco.
- Android recibe enlaces compartidos como `ACTION_SEND` de tipo `text/plain` en dos destinos. **Compartir → InstaRush** abre el enlace directamente en el navegador principal, reutilizando su Activity si ya existe (`singleTask`). **Compartir → InstaRush Quick** abre una Activity translúcida con una ventana Compose. Su WebView se crea al abrirla y comparte las cookies locales del navegador normal, con su propio historial. El formulario de Instagram se muestra dentro de la Activity cuando hace falta iniciar sesión o verificar la cuenta. El borrado local cierra una ventana que todavía tenga la sesión anterior.
- Para descargar, el flujo recomendado empieza en **Ajustes → Iniciar sesión**. En modo invitado Instagram puede mostrar o reproducir contenido público sin exponer un archivo detectable; se comprobó en reels y publicaciones de vídeo que sí funcionaron tras iniciar sesión. Las cookies de Instagram persisten solo en el almacén local del WebView de cada instalación. InstaRush no las copia a un almacén propio ni las envía a un servidor de InstaRush. Si WebView tiene una cookie de sesión para el inicio de Instagram, **Ajustes → Cuenta de Instagram** muestra el recuento y el tamaño aproximado de esa cabecera de cookies en UTF-8, sin mostrar sus valores. La papelera y la opción **Borrar datos de navegación** (disponible cuando no se detecta sesión) reutilizan el borrado local con confirmación y conservan los archivos guardados. La detección y el procesamiento se ejecutan en el dispositivo y el contenido se obtiene directamente de Instagram y sus servidores de medios.
- El destino **InstaRush Quick** declara un icono adaptativo propio con fondo verde. Si el selector agrupa ambos destinos en una sola entrada, Android puede mostrar el icono general de InstaRush en el grupo.
  El encabezado de la ventana usa la misma etiqueta que el destino de compartir: **InstaRush Quick** en release e **InstaRush Quick Debug** en debug.
- La ventana rápida conserva `img_index` de publicaciones y el ID válido de una story compartida. Usa metadatos acotados ya cargados por Instagram y confirma la página antes de aceptar un resultado. Los carruseles mantienen su orden; las stories fijan el elemento resuelto aunque avance el visor; los perfiles ofrecen avatar, historias activas y una cuadrícula de publicaciones que carga más al desplazarse. Cuando no se puede identificar un archivo ofrece **Abrir en el navegador**. Las vistas previas pasan por la misma política CDN y se mantienen en memoria. La descarga usa el mismo `DownloadManager` y álbum `DCIM/InstaRush`.
- En una publicación de un solo vídeo, Quick puede identificar el reproductor por el código de su publicación, su ID de medio o su coincidencia con los metadatos de la página canónica. Para un reel directo, Quick puede convertir el código público del enlace a su ID numérico y verificar el único reproductor por ese ID o por el archivo exacto registrado para él. En una historia compartida sin ID en el reproductor ni posición fiable, Quick puede confirmar la identidad por la vista previa o, si la ruta conserva el ID solicitado, por la coincidencia exacta del archivo detectado y las pistas registradas para ese ID. La URL de la página por sí sola no identifica la historia visible.
- Si la cabecera del perfil se carga antes que sus publicaciones, la ventana rápida sigue consultando la página durante la resolución inicial y muestra la cuadrícula en cuanto encuentra publicaciones. Si vence la espera sin encontrar ninguna, conserva el perfil y ofrece **Reintentar** o **Abrir en el navegador** en la pestaña **Publicaciones**.
- Un perfil compartido ofrece **Destacadas** como pestaña separada de **Historias**. Las colecciones se identifican por enlaces del perfil o metadatos asociados a esa cuenta; al abrir una se resuelven los elementos en el orden de Instagram y se guarda el elegido con **Descargar selección**. Si solo se resuelve parte de la colección, siguen disponibles los archivos identificados. Volver devuelve a la lista del perfil; **Abrir en el navegador** abre la colección cuando ese es el contenido solicitado.
- El botón **foto de perfil**, junto a **@usuario**, descarga la imagen desde cualquiera de las pestañas (**Historias**, **Destacadas** y **Publicaciones**), sin cambiar la selección de historias.
- Solo en carruseles de Quick (enlace directo o publicación abierta desde un perfil), el icono **Seleccionar varios**, junto a la X de la cabecera, o una pulsación prolongada activa la selección por ID. La cabecera conserva su título y el icono alterna el modo. Debajo de las miniaturas, una franja animada muestra cuántos de los archivos disponibles están marcados. La casilla de la derecha distingue ninguno, algunos y todos: al tocarla marca todos los disponibles o los desmarca si ya estaban todos marcados. El botón **Guardar N archivos** guarda la selección; con cero marcados se muestra **Guardar selección** desactivado. El elemento visible es independiente de los marcados; solo se marcan archivos detectados y aún no guardados durante la visita. El peso sigue al elemento visible. El ViewModel conserva los resultados por ID y ejecuta el lote en orden con un `startTracked()` por archivo. Un fallo individual no interrumpe el lote; una pausa permite continuar los pendientes y el resumen permite reintentar los fallidos. Detener deja terminar el archivo actual. La cola vive en memoria del ViewModel: sobrevive a una rotación, pero no al cierre, a un nuevo enlace ni a la muerte del proceso.
- En Quick, las vistas previas en caché se dibujan sin esperar un turno y las solicitudes activas para la misma URL comparten transferencia y decodificación. La vista grande dispone de un turno reservado. Con el carrusel quieto se precargan sus vecinos inmediatos, uno por vez; durante un deslizamiento, la vista que entra puede aprovechar una precarga en curso. Al asentarse otra página o salir se cancela la precarga que ninguna vista necesita. La precarga no cambia la variante que se guarda.
- Para las fotos, Quick conserva la variante de mayor resolución verificable que Instagram haya expuesto en los metadatos del mismo medio. La compara por número de píxeles cuando ambas dimensiones están disponibles y por ancho si ninguna variante tiene ambas dimensiones. Conserva la miniatura por separado y guarda los bytes del archivo recibido sin recomprimirlos.
- Antes de guardar, el navegador y **InstaRush Quick** muestran las dimensiones de la variante seleccionada cuando están disponibles. Se consulta el peso en segundo plano con `HEAD` y, si hace falta, `Range: bytes=0-0`, bajo la política CDN de la descarga. La consulta no consume el cuerpo ni bloquea el botón; si no aporta un tamaño válido, se indica que el peso es desconocido. Quick usa `?×?` para dimensiones desconocidas y muestra el peso en la esquina inferior derecha de la vista previa seleccionada. Al guardar, la etiqueta pasa a mostrar el tamaño real del archivo principal; la ventana omite el texto del álbum y de la ruta.
- Ambos flujos muestran los bytes descargados, el total y el porcentaje cuando la respuesta de descarga declara el tamaño. Si no lo declara, la barra es indeterminada y mantiene el contador. En vídeos de pistas separadas se suman los bytes de vídeo y audio; después se muestra **Preparando vídeo…** hasta publicar el MP4 y se indica el peso del archivo guardado.
- Para un vídeo, ambos flujos ofrecen **Guardar vídeo** y **Guardar fotograma (PNG)**. En Quick, la segunda acción es un botón circular junto al principal. Al seleccionar un vídeo de un carrusel, la fila le hace sitio con una transición de ancho, opacidad y escala; al volver a una foto, el botón principal recupera todo el ancho. El progreso, los errores y la confirmación del fotograma se muestran debajo de la fila. `DownloadRequest.VideoFrame` usa la misma política de descarga y solo solicita la pista de vídeo si el audio viene separado. La plataforma extrae el fotograma 5 (el sexto, o el último si hay menos de seis), respeta la orientación y publica un PNG sin reescalado ni compresión con pérdida en `DCIM/InstaRush`. Para contenedores sin acceso por índice, como WebM o un MP4 fragmentado, se decodifican los fotogramas en orden. Se muestra **Extrayendo fotograma…** tras la transferencia; los temporales se limpian al completar, fallar o cancelar.
- Los enlaces cortos `/s/…` cuyo token identifica una colección `highlight:<id>` funcionan aunque Instagram conserve esa ruta. El navegador reconoce la destacada, ajusta el visor si se colapsa y comprueba el indicador del visor antes de aceptar un archivo visible. La ventana rápida mantiene separado el `story_media_id` de la colección y comprueba la pertenencia del elemento compartido antes de ofrecerlo.

## Diagnóstico del carrusel de Quick

En un teléfono físico con la APK debug, inicia una grabación de **Seguimiento del sistema** con las
categorías de gráficos y vistas y el seguimiento de aplicaciones depurables. Abre Quick, recorre un carrusel
y vuelve sobre los mismos elementos sin cerrar la ventana. En la traza, compara `InstaRush carousel scroll`
con Frame Timeline y con `InstaRush carousel preview wait` o `InstaRush carousel preview cached`.
Las marcas no incluyen enlaces ni identificadores de fotos. Si se pierden fotogramas con la imagen
en caché, la espera de carga no explica ese tramo.

## Release hardening (Step 7, medido en el AVD `sleepy3`, API 36)

- R8 full mode + resource shrinking: **APK release 2,56 MB / AAB 3,46 MB**
  (debug con Compose tooling: 31,6 MB). `lintVitalRelease` en verde.
- Baseline Profile generado en emulador desde el arranque a la bienvenida
  (14.858 reglas): `app/src/release/baselineProfiles/baseline-prof.txt`
  (srcDir `release/baselineProfiles` que registra AGP 9.1; bajo `generated/`
  NO se fusiona y el APK saldría solo con perfiles de librerías — verificado
  buscando las clases propias en el perfil fusionado y en el reescrito por R8).
  Alcance consciente: solo startup; los caminos calientes (WebView,
  detección, descarga, mux) quedan fuera del perfil.
  Regenerar con `:baselineprofile:connectedBenchmarkAndroidTest`.
- Firma release: `app/build.gradle.kts` define `signingConfig releaseExternal`
  alimentado desde el `key.properties` local e ignorado de la raíz (ver
  `key.properties.example`), que apunta a un keystore fuera del VCS; las
  contraseñas llegan por `INSTARUSH_KEYSTORE_PASSWORD`/`INSTARUSH_KEY_PASSWORD`
  al compilar. Sin ese fichero local, el release se genera **sin firmar**
  (unsigned) y no es publicable. Todas las actualizaciones futuras exigen
  conservar esa misma clave.
- Identidad de firma inicial: la v0.2.0 externa nunca se publicó y su snapshot no
  define `signingConfig` (solo existían instalaciones locales firmadas con la
  clave debug automática), así que la primera release del repo estrena un
  keystore de release nuevo fuera del VCS (alias `instarush`, RSA 4096; huella
  SHA-256 del certificado: `f863d6a09ec15c57b00267b511f84f1688ca7161d7edaa43ffa118f56931d189`).
  Ese keystore es desde ahora la identidad de firma a conservar, con copia de
  seguridad bajo control del propietario. La instalación local debug de la
  v0.2.0 se desinstala una vez al pasar a la release firmada (la galería
  `DCIM/InstaRush` se conserva; solo se pierde la sesión WebView local).
  Los módulos `:macrobenchmark`/`:baselineprofile` usan el build type
  `benchmark` de `:app` (perfilable, firmado con debug) — AGP 9 casa el
  target por nombre de build type, sin `testBuildType`.
- Macrobenchmark de arranque a la bienvenida (`CompilationMode.None`, 5
  iteraciones): **mediana TTID 244,8 ms** (rango 178–300 ms tras la primera
  corrida fría de 3.157 ms). El error EMULATOR se suprime explícitamente:
  las cifras son indicativas (solo comparables antes/después en el mismo
  AVD), no representativas de dispositivos reales.
- Instrumentados en el mismo AVD: `:platform:connectedDebugAndroidTest`
  5/5 y `:app:connectedDebugAndroidTest` 2/2 en verde. Las muestras AV de
  test se regeneraron con ffmpeg (`-use_editlist 0`, sin priming AAC que
  MediaExtractor reporta como tiempo negativo).

## Validación local del Step 8 (emulador, sin cuentas)

Ejecutado en el AVD `sleepy3` (API 36) antes del cutover:

- Instrumentados reales: `:platform:connectedDebugAndroidTest` 8/8 (MediaStore
  con pending y cancelación, mux de muestras regeneradas, y fixtures del
  detector DOM en WebView contra HTML local: vídeo visible → `ready`,
  formulario de login visible → `login`, página sin medios → `empty`) y
  `:app:connectedDebugAndroidTest` 2/2 (smoke Compose).
- UI real en emulador: bienvenida legible en claro y oscuro (la raíz lleva
  `Surface` para aportar fondo y color de contenido; sin ella el título
  quedaba oscuro sobre oscuro en oscuro — detectado por captura), rotación
  sin perder la pantalla, Instagram real carga en el WebView (landing sin
  sesión), intent compartido `SEND` con un enlace `/p/…` abre la URL y
  sincroniza la barra, y «Detectar archivo» ante el muro de login responde
  «No se encontró un archivo visible…» sin ofrecer guardado falso.
- Arranque en frío comparativo (`am start -W`, mismo AVD, 5 corridas,
  emulador ruidoso → indicativo): v0.2.0 (APK del snapshot) ≈ 3,0 s de
  mediana; nueva versión en build benchmark ≈ 2,1 s. El TTID del
  macrobenchmark (build benchmark) fue 244,8 ms de mediana.
- Pendiente del usuario (matriz §13 del plan, requiere dispositivo real y
  cuentas autorizadas): post/carrusel/reel/stories/destacadas públicas y
  privadas con cuenta seguidora y sin seguir, flujo de login y vuelta al
  enlace, challenge/429 naturales, rotación/teclado/muerte de proceso en
  dispositivo, WebView antigua sin document-start, instalación sobre
  v0.2.0 con la misma firma y comparación de tiempos en la misma red.

## Baseline

v0.2.0 compilaba en esta máquina (JDK 21, SDK 36, Gradle 9.3.1/AGP 9.1.0) y
su APK de referencia está en el snapshot. Sin dispositivo/emulador conectado
durante la reescritura: no hay tiempos base de arranque/detección/descarga ni
versión de Android System WebView registrada; pendientes para Fase 7/8 con
dispositivo real.
