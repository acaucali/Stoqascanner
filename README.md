# Stoqa Card Scanner

Aplicación JavaFX de escritorio para recibir PDFs de cartas TCG y mantener un inventario local. Es un proyecto independiente de Stoqa y no reutiliza sus servicios ni su base de datos.

## Requisitos y ejecución

- Java 21
- Maven 3.9 o superior
- Tesseract OCR instalado para identificar texto localmente

Ejecuta `mvn javafx:run` o `./run.ps1`. La primera ejecución necesita acceso a Maven Central. La base SQLite se guarda en `%USERPROFILE%\.stoqa-card-scanner\stoqa-card-scanner.db`; Flyway aplica las migraciones al iniciar.

## Flujo de escaneo e identificación

Desde **Nuevo escaneo**, selecciona un PDF de hasta 100 MB y la rareza de referencia del cargue. El documento original queda guardado en el equipo y se crea una página pendiente por cada carta. En **Mini inventario**, el OCR local lee cada página y consulta el catálogo de Yu-Gi-Oh! por passcode/set code; si esa búsqueda no resuelve la carta, reintenta por nombre. La rareza seleccionada se usa para distinguir variantes del mismo código cuando coincide con el catálogo. Cuando nombre, impresión y rareza son inequívocos, la carta se identifica y el sistema avanza automáticamente. Las páginas ambiguas o no reconocidas quedan disponibles para revisión; no se guarda una rareza adivinada.

Las copias se agrupan por juego e impresión. El dashboard presenta datos reales de la base local. El historial permite buscar cargues por nombre, número, juego o estado.

## Precios y moneda

La tasa COP/USD es configurable y se inicializa en 1 USD = 4.000 COP. Puedes cambiarla desde el panel del valor referencial del dashboard; queda guardada localmente.

El escaneo y la actualizacion de precios consultan el catalogo publico de YGOPRODeck sin credenciales. Para la rareza seleccionada, se toma el valor maximo de `set_price` entre sus impresiones; si no hay valor, se guarda 0 USD. El dashboard convierte a COP con la tasa configurable.

## Estructura

- `application`: inicio de JavaFX
- `ui`: vistas FXML y controladores
- `recognition`: OCR y proveedor de catálogo
- `pricing`: proveedores de precios
- `persistence`: SQLite y migraciones Flyway
- `export`: generación de libros Excel

Los PDFs, base de datos y exportaciones deben permanecer fuera de SQLite; los archivos se guardan localmente.


## OCR configuration

OCR uses the local Tesseract executable through `TesseractCliOcrEngine`; no fixed machine path or bundled native OCR library is required. If Tesseract is not on `PATH`, set `STOQA_TESSERACT` to the executable path. The default language is `eng`; set `STOQA_OCR_LANGUAGE` to installed data such as `eng+spa`. Set `STOQA_TESSDATA` to the traineddata directory when needed.

Configuration: `STOQA_OCR_DPI` (default 360), `STOQA_OCR_TIMEOUT_SECONDS` (20), and optional `STOQA_OCR_DEBUG_DIR`. Java properties are `stoqa.tesseract.path`, `stoqa.ocr.language`, `stoqa.ocr.tessdata`, `stoqa.ocr.dpi`, `stoqa.ocr.timeoutSeconds`, and `stoqa.ocr.debugDir`.

OCR regions can be overridden with `STOQA_OCR_REGION_POKEMON_NAME`, `STOQA_OCR_REGION_POKEMON_NAME_WIDE`, `STOQA_OCR_REGION_POKEMON_TRAINER_NAME`, `STOQA_OCR_REGION_POKEMON_TYPE`, `STOQA_OCR_REGION_POKEMON_CODE`, `STOQA_OCR_REGION_POKEMON_NUMBER`, `STOQA_OCR_REGION_POKEMON_CODE_CONTEXT`, `STOQA_OCR_REGION_YUGIOH_NAME`, `STOQA_OCR_REGION_YUGIOH_CODE`, and `STOQA_OCR_REGION_YUGIOH_PASSCODE`. Each value is `top,bottom,left,right` as 0-to-1 page ratios. With `STOQA_OCR_DEBUG_DIR`, each page writes the rendered source, region crops, and `ocr-result.json` with raw and normalized OCR, confidence, validation state, and reason.

Real PDF OCR integration tests use `STOQA_TEST_POKEMON_PDF` and `STOQA_TEST_YUGIOH_PDF`. If either variable is absent, its PDF integration test is skipped while unit tests still run.
