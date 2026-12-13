# Agent instructions

## Project

InstaRush es una app Android para usuarios que quieren guardar contenido de
Instagram sin salir de la app: abre Instagram en su navegador integrado,
detecta el archivo visible en pantalla y lo guarda en el álbum
`DCIM/InstaRush`.

- **No usar emulador:** nunca arrancar, instalar ni probar la app en un
  emulador de Android (ni AVD/`emulator.exe`/`adb`), salvo petición expresa
  del usuario en ese momento. La verificación del agente es compilación,
  lint y tests unitarios; la prueba en dispositivo la hace el usuario.
- Plataforma Android 10 o posterior (minSdk 29; compileSdk/targetSdk 36).
  Stack fijado y verificado compilando: Kotlin 2.4.21, Gradle Wrapper 9.3.1,
  AGP 9.1.0, Jetpack Compose (BOM 2026.02.01) con Material 3, OkHttp 5.3.2,
  WebKit 1.18.0 y Coroutines 1.10.2. Build en Windows con JDK 21 (toolchain
  de `:domain`; bytecode objetivo JVM 17) y Android SDK 36. La matriz
  completa vive en `gradle/libs.versions.toml`.
- Qué vive dónde: UI Compose (Material 3), pantalla de navegador y menú de
  cuenta en `app/`; lógica de dominio pura en Kotlin, sin Android, en
  `domain/`; WebView con el detector inyectado, descarga, galería/
  MediaStore y mux de MP4 en `platform/`; detector TypeScript en
  `platform/detector-ts/`, compilado con esbuild a los assets de
  `platform/`; especificación y decisiones en `docs/REWRITE-SPEC.md`.
- Estado anterior: la implementación v0.2.0 quedó archivada fuera de este
  árbol en `instarush-snapshot-v0.2.0-20261212` (no borrar hasta confirmar
  el cutover) y no debe restaurarse salvo petición expresa. Esta es una
  reescritura total en Kotlin con el mismo applicationId
  `com.instarush.android`.
- Estado actual: no hay ninguna release de GitHub publicada todavía; la
  reescritura total tiene decidida como primera release la `v0.2.0`
  (`versionName`/`versionCode` se fijan en el bump sobre `main`). Funciona el navegador de Instagram
  integrado con sesión local en el propio WebView. Funciona detectar el
  archivo visible (foto, reel, elemento de carrusel, story activa o
  destacada) y guardarlo en `DCIM/InstaRush` vía MediaStore, incluido el
  MP4 de story/destacada (progresivo, o pistas de vídeo/audio separadas
  unidas sin recodificar). La primera release pública de la reescritura
  (cutover de v0.2.0) es el siguiente hito.

## Commands

Run from the repository root, on Windows (PowerShell), with the project's
real commands only — never invent one. Prerequisites: JDK 21 and Android
SDK 36 installed.

```powershell
# Dependencies of the TypeScript detector (Node.js):
Set-Location platform\detector-ts; npm install; Set-Location ..\..
.\gradlew.bat assembleDebug    # APK: app\build\outputs\apk\debug\app-debug.apk

# Regenerate the detector bundle (committed assets
# platform\src\main\assets\detector.js and detector-bootstrap.js):
Set-Location platform\detector-ts; npm run build; npm run test:ts; Set-Location ..\..

# Regenerate the baseline profile (needs a device/emulator):
.\gradlew.bat :baselineprofile:connectedBenchmarkAndroidTest

# Lint:
.\gradlew.bat lintDebug lintVitalRelease

# Unit tests:
.\gradlew.bat :domain:test :app:testDebugUnitTest :platform:testDebugUnitTest

# Apply curated release notes/title after publishing (see Flujo de trabajo):
gh release edit vX.Y.Z --title "vX.Y.Z - The <Tema> Update" --notes-file <UTF-8 notes file>
```

Detalles:

- Gradle genera la APK debug en `app/build/outputs/apk/debug/app-debug.apk`.
  Guarda las copias para probar en dispositivo en `artifacts/debug/` (ignorado
  por Git), con un nombre como `instarush-<motivo>-debug.apk`. No dejes copias
  en la raíz del repositorio.
- No hay tarea de formateo configurada (sin ktlint/spotless/detekt): se
  sigue `.editorconfig` (UTF-8/LF; indentación de 4 en Kotlin, 2 en
  TS/JSON/TOML/XML/MD; máximo 120 columnas en Kotlin).
- El bundle del detector va **versionado**: si cambia `platform/detector-ts`,
  se regenera con `npm run build`, se ejecuta `npm run test:ts` y se
  commitean los assets generados.
- Los tests instrumentados (`assembleDebugAndroidTest` para compilarlos y
  `:platform:connectedDebugAndroidTest` / `:app:connectedDebugAndroidTest`
  para ejecutarlos) necesitan emulador o dispositivo; no forman parte de
  la verificación rápida anterior.

## Shell en Windows (OpenChamber)

- **Sin ventana de consola visible.** Antes de cualquier build/test pesado,
  usa la cola `heavy.cjs` del harness siempre oculta: nunca invoques
  directamente el ejecutable de OpenChamber Server con `heavy.cjs wait|claim`
  desde la shell visible, porque abre una ventana cmd/PowerShell en el
  monitor principal. Lanza tanto la espera (`wait`) como la ejecución
  (`claim`) dentro de un proceso hijo oculto
  (`Start-Process pwsh -WindowStyle Hidden ...` o equivalente), con
  `ELECTRON_RUN_AS_NODE=1` definido en ese proceso hijo, y recoge el
  ticket/salida desde ahí. Si la cola oculta complica una tarea puntual,
  avisa y pregunta antes de lanzarla visible; no la lances visible por defecto.

## Architecture

Target structure:

```text
app/                   Compose (Material 3) UI, browser screen, account menu
domain/                pure Kotlin logic, no Android (policies and models)
platform/              WebView, download, gallery/MediaStore, MP4 mux
platform/detector-ts/  TypeScript detector, bundled with esbuild into
                       platform/src/main/assets/detector.js and
                       detector-bootstrap.js (generated, committed)
docs/REWRITE-SPEC.md   frozen specification and rewrite decisions
macrobenchmark/        startup macrobenchmark module
baselineprofile/       baseline profile generation module
assets/                README imagery (banner)
gradle/libs.versions.toml  pinned dependency and SDK matrix
```

Decisiones no negociables de este proyecto:

- Persistencia: no hay persistencia fría del último enlace ni de la
  sesión en disco propio — solo `SavedStateHandle`/proceso; la sesión de
  Instagram vive en el WebView del dispositivo y se borra desde
  **Cuenta → Borrar sesión local**. La salida guardada vive en el álbum
  `DCIM/InstaRush` vía MediaStore. Sin Room, DataStore, Retrofit,
  Navigation Compose, Coil ni WorkManager en el primer corte. El bundle
  generado del detector (`detector.js`, `detector-bootstrap.js`) **sí se
  commitea**; antes de cambiar el detector se regenera con
  `npm run build` en `platform/detector-ts`. No existe esquema de base de
  datos que migrar: si algún día aparece, se documenta aquí antes de
  cambiar un formato existente.
- Copy visible al usuario: la UI está en español y todo el copy vive en
  `app/src/main/res/values/strings.xml`; nunca hardcodear strings,
  tooltips ni textos de diálogo en los composables/widgets.
- Gestión de estado y capas: `:domain` (Kotlin puro, sin dependencias de
  Android) define políticas, modelos y puertos; `:platform` implementa
  esos puertos sobre Android (WebView, OkHttp, MediaStore, mux); `:app`
  contiene la presentación Compose y sus ViewModels. Inyección de
  dependencias manual (composition root), sin Hilt.
- Código de plataforma que no puede ir en la capa principal: todo el
  acceso a Android (WebView y su bridge con el detector JS, descarga/
  DownloadManager, MediaStore, MediaExtractor/MediaMuxer y el logger de
  Android) vive únicamente en `:platform`, tras los puertos de
  `:domain`. `:domain` nunca importa APIs de Android.
- Versiones fijadas de dependencias y por qué: el pin de
  `gradle/libs.versions.toml` es el conjunto estable que compila contra
  SDK 36 — AGP 9.1.0 recomienda como máximo compileSdk 36 y esta máquina
  no dispone de la plataforma android-37 que exigen las últimas estables
  de Compose/core/OkHttp/Coroutines. Nunca subir a alpha/beta/rc ni
  subir un pin sin resolver ese conflicto; el ajuste, si lo hay, baja un
  escalón estable dentro de la misma línea y se anota en
  `docs/REWRITE-SPEC.md`. El Wrapper Gradle 9.3.1 es el probado con
  AGP 9.1.0 y no se regenera a otra versión sin verificar la matriz.
- Keep time-dependent logic testable by injecting a clock; never call
  time sources directly (`Instant.now()`, `System.currentTimeMillis()`,
  `System.nanoTime()`) in domain logic that has tests — inject a clock
  (and an RNG where randomness is needed).

## Convenciones

- **Idioma**: código, comentarios, mensajes de commit y notas de release
  en **inglés**. La UI está en español; todo el copy vive en
  `app/src/main/res/values/strings.xml`, nunca en los widgets.
  Documentación de trabajo (`docs/REWRITE-SPEC.md`, `AGENTS.md`,
  `README.md`): puede estar en español, salvo que el usuario pida lo
  contrario.
- **Commits**: convencionales, en inglés, con scope (`feat(platform): …`,
  `fix(app): …`, `docs(spec): …`, `chore`, `ci`, `refactor`, `test`). El
  cuerpo explica el *porqué*; el diff ya dice el *qué*. Sin commits
  `WIP` en `dev`.

## Flujo de trabajo (acordado con el usuario)

Detalle de arquitectura y decisiones en `docs/REWRITE-SPEC.md`.

1. Todo el trabajo nuevo en la rama `dev`. Hacer push a `dev` **no publica
   nada**: las releases son manuales. `main` permanece estable y **solo se
   toca con autorización explícita del usuario**.
2. **Paso a paso**: espera a que el usuario pida módulos o cambios
   concretos; no generes la app entera de golpe. Al terminar, indica qué
   debe probar el usuario.
3. **Aviso previo**: no se hacen commits ni pushes sin avisar antes. Propón
   el mensaje y espera el OK. «Haz los commits» autoriza commit **y push a
   `dev`** a la vez, sin lanzar ninguna release: el trabajo nunca se queda
   solo en local. Nunca autoriza tocar `main`.
4. **`main` y releases, solo a petición**: el merge o push a `main` se hace
   únicamente cuando el usuario lo pide, tras verificar el
   bloque/funcionalidad en su máquina. El agente nunca toca `main` por
   iniciativa propia, ni siquiera con «Haz los commits». Ese push **no
   publica nada**. La release se lanza después, solo cuando el usuario lo
   pide y elige la versión: `minor` (sube la minor), `patch` (sube el
   parche) o `exact` (`vX.Y.Z` indicada). Antes de ejecutar, el agente
   confirma el tag calculado y propone el `<Tema>` de las notas. Por
   defecto **toda release lleva tema**, también los patch; solo se omite
   si el usuario pide explícitamente «sin tema», y entonces el título es
   `vX.Y.Z` y las notas se organizan por cambios, sin sección temática.
   Espera el OK del tag y del tema/notas.
5. **Versiones y notas**: en este proyecto no hay workflow de CI de
   releases: el agente fija a mano `versionName`/`versionCode` en
   `app/build.gradle.kts` en el commit de bump de la release (sobre
   `main`, tras el OK del punto 4; es el único commit directo autorizado
   en `main`), crea el tag a mano solo tras ese OK y publica en GitHub
   con `gh release create`. Antes de crear la release, escribe
   `release-notes/vX.Y.Z.md` (carpeta local, en `.gitignore`) con la
   primera línea `<!-- title: vX.Y.Z - The <Tema> Update -->` (o
   `<!-- title: vX.Y.Z -->` sin tema),
   como borrador curado confirmado con el usuario, y publica título y
   notas con `gh release create`/`gh release edit` según el comando de
   la sección Commands, sin tocar los assets. El estilo de las notas curadas sigue el modelo de sleepy3 descrito en «Notas y títulos». La firma usa la credencial
   externa del proyecto (fuera del repo); si falta, la release se detiene
   antes de publicar.
6. **Documentación como parte del cambio**: actualiza
   `docs/REWRITE-SPEC.md` si cambia el comportamiento o la
   arquitectura, y `README.md` si el cambio es visible para el usuario.

### Releases en detalle

#### Disparador y versiones

| Disparador | Versión | GitHub |
|---|---|---|
| Petición de release con `bump=minor` sobre el tag semver más alto `vA.B.C` | `vA.(B+1).0` (sube la minor, parche a cero) | Latest |
| Petición de release con `bump=patch` sobre el tag semver más alto `vA.B.C` | `vA.B.(C+1)` (sube el parche) | Latest |
| Petición de release con `bump=exact` y versión `X.Y.Z` indicada | `vX.Y.Z` (la indicada) | Latest |

- No hay releases automáticas: ni los pushes a `dev` ni los pushes a
  `main` publican nada. La release la ejecuta el agente a mano con `gh`,
  solo tras la petición, la elección de versión y el OK del punto 4 del
  Flujo de trabajo.
- No existen tags todavía: la primera release es `exact v0.2.0` (decisión
  del propietario: empezar por debajo de 1.0.0; el bump sobre `main` fija
  `versionName` y `versionCode`); sin un tag previo no se calculan
  `minor` ni `patch`.
- La release se ejecuta desde `main`: el tag apunta al commit de bump en
  `main`. Fuera de ese commit de bump autorizado, nunca se commitea
  directamente en `main`; los cambios llegan por merge/push de `dev`
  autorizado.
- Los tags los crea el agente a mano tras el OK; nunca se crean por un
  push a `dev` o a `main`.
- La siguiente versión sale del tag semver más alto del repositorio
  (`git tag --sort=-v:refname`). `minor` incrementa la minor y pone el
  parche a cero; `patch` incrementa el parche; `exact` publica la
  versión indicada, que debe ser mayor que el último tag.
- Android: el `versionCode` se fija en el commit de bump como
  `major * 1.000.000 + minor * 1.000 + patch` (asumiendo minor y patch
  menores de 1000), monótono entre versiones. El placeholder actual en
  `dev` (`3` con `1.0.0`, sin publicar) se sustituye por la fórmula en el
  primer bump (para la `0.2.0`: `2000`).
- Los builds locales siguen usando el valor del archivo de versión del
  proyecto (`app/build.gradle.kts`); no hay override externo de versión.
- Antes de crear tag o release, comprobar si ya existe un tag/release
  `vX.Y.Z` (`git tag -l` y `gh release view`): si existe, parar y
  reportar; no se duplican releases ni se sobrescriben títulos o notas
  ya curados.
- Con `exact`, un tag que ya existe en otro commit o una versión menor o
  igual al último tag hacen parar la release antes del bump y del build.

#### Notas y títulos

- Referencia de estilo: las releases con tema de sleepy3, p. ej.
  `v0.4.3 - The AMOLED Update`
  (https://github.com/Juankyyy/sleepy3/releases/tag/v0.4.3). El agente
  clasifica internamente los commits convencionales entre el tag
  anterior y HEAD (en la primera release, desde el inicio de la
  reescritura) para componer las notas, pero lo publicado **con tema**
  usa la estructura narrativa siguiente, no buckets por tipo de commit.
- Formato del título curado: `vX.Y.Z - The <Tema> Update`, donde
  `<Tema>` resume en inglés lo más importante (Title Case; siempre
  termina en `Update`). Se propone antes de lanzar y se espera el OK
  del usuario. Sin tema (solo si el usuario pide «sin tema»), el título
  es `vX.Y.Z` y se aplica el formato mínimo descrito abajo.
- **Con tema**, el cuerpo (tras la línea de metadato del título) sigue
  este orden:
  - **Apertura:** un párrafo de 2–3 frases que resume la release, con
    la novedad principal en negrita y —solo cuando sea cierto— una
    declaración de impacto nulo (p. ej. «No account, permission or
    gallery changes.»). Nunca afirmar un impacto nulo que no se haya
    verificado en el diff.
  - **Secciones temáticas:** de 1 a 3 secciones
    `## <emoji> <frase del tema>`, con un emoji semántico elegido por
    sección. Cada una ocupa uno o dos párrafos cortos que empiezan por
    cómo se usa, con la ruta de UI en negrita conservando las etiquetas
    de la app en español (p. ej. **Detectar archivo → Guardar**,
    **Cuenta → Borrar sesión local**), y explican el porqué (decisión
    de diseño o restricción de la plataforma) y el alcance en la app.
  - **Resto:** `## ✨ What's new` con bullets de una o dos líneas y
    lead-in en negrita, para lo demás que merezca mención.
  - **Técnico:** solo si hay cambios técnicos relevantes,
    `## 🛠 Under the hood` con bullets sobre piezas internas
    (módulos/puertos, bundle del detector, MediaStore/mux),
    especificidades de plataforma, almacenamiento/migraciones y qué
    cubren los tests. Solo hechos reales del cambio.
  - **Limitaciones:** solo si hay una limitación conocida,
    `## ⚠️ A note on <tema>` explicando el síntoma, su causa y qué
    haría falta para resolverla. Omitir si no la hay; nunca inventar
    una advertencia.
  - **Cierre:** última línea `**Full changelog**: <URL de compare entre
    el tag anterior y este>`. En la primera release, sin tag anterior,
    esta línea se omite.
- **Sin tema:** formato mínimo (modelo: sleepy3 `v0.4.5`): título
  `vX.Y.Z`, sin párrafo de apertura, sin secciones temáticas y sin
  línea de changelog. El cuerpo es solo encabezados `###` sin emoji
  (`### Features`, `### Fixes`, `### Performance` o `### Maintenance`,
  solo los que tengan cambios) con bullets de una línea por cambio.
- Esqueleto con tema:

  ```markdown
  InstaRush X.Y.Z adds **<novedad principal>**. <contexto breve>. No <…> changes.

  ## 📸 <tema 1>

  <cómo se usa y por qué>

  ## ✨ What's new

  - **<lead>** <resto>

  ## 🛠 Under the hood

  - <detalle técnico real>

  **Full changelog**: <URL compare>
  ```

- Las notas curadas no viven en el repo: `release-notes/` está en
  `.gitignore`. La primera línea de `release-notes/vX.Y.Z.md` lleva el
  título:

  ```html
  <!-- title: vX.Y.Z - The <Tema> Update -->
  ```

  (sin tema: `<!-- title: vX.Y.Z -->`).

- La release se crea ya con título y notas curadas confirmados
  (`gh release create --title ... --notes-file ...`); si después hay
  que corregirlos, se aplican con el comando de la sección Commands
  (`gh release edit`), que no toca los assets de la release. El cuerpo
  publicado en GitHub coincide con `release-notes/vX.Y.Z.md` salvo la
  línea inicial de metadato `<!-- title: ... -->`, que no se publica
  como línea visible de las notas.
- Estilo general: inglés, contexto breve, sin repetir en las notas lo
  que vive en el `README.md` (instalación, datos, requisitos y
  actualización). Los emojis de sección son semánticos en el formato
  con tema; en el formato sin tema los encabezados no llevan emoji.
- El fichero de notas se escribe a mano en UTF-8 (nunca generado por un
  pipeline de consola) y, tras publicar, se relee el body en GitHub
  para comprobar que no hay mojibake y que los assets y tamaños
  declarados son los reales.

#### Assets y firma

- El agente compila el APK release firmado desde el commit del tag en
  `main` y adjunta `instarush-vX.Y.Z.apk` y su `.sha256` a la release
  de GitHub. El canal de GitHub es sideload del APK; el AAB
  (`bundleRelease`, orientado a Play App Signing) no se adjunta salvo
  petición expresa.
- La credencial de firma (keystore y contraseñas) se guarda fuera del
  repo y se conserva: solo viaja por configuración local no versionada
  (los patrones `*.keystore`, `*.jks`, `key.properties` y
  `keystore.properties` ya están en `.gitignore`) o, si algún día se
  adopta CI, por los secrets del repo. Si falta la credencial o la
  configuración de firma, la release se detiene antes de publicar;
  nunca se publica un artefacto de release sin firmar o firmado con
  credenciales de debug/desarrollo.
- La credencial de firma se guarda fuera del repo y se conserva: si se
  pierde, no se podrá actualizar sobre las instalaciones firmadas con
  ella (actualizar sobre v0.2.0 ya exige la clave con la que se firmó
  aquella), así que el keystore se protege con copia de seguridad bajo
  control del dueño del proyecto y nunca se commitea ni se sube a
  GitHub como artefacto.
