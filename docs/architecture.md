# Arquitectura inicial

## Límites

Stoqa Card Scanner es una aplicación de escritorio autónoma. SQLite es su fuente de persistencia; ninguna pantalla depende de una API o servidor remoto para leer datos ya guardados.

## Capas

- `application`: ciclo de vida JavaFX y ensamblaje inicial.
- `ui`: FXML, CSS y controladores delgados.
- `persistence`: conexión SQLite, esquema Flyway y consultas de repositorio.
- `upload`, `document`, `processing`, `recognition`, `catalog`, `pricing`, `inventory`, `export`, `integration`, `configuration`: módulos que se añadirán a medida que se construyan sus casos de uso.

## Persistencia

El archivo `stoqa-card-scanner.db` se almacena en el directorio de usuario bajo `.stoqa-card-scanner`. Se puede configurar con la propiedad Java `stoqa.dataDir`. Flyway versiona el esquema. El primer esquema separa cargues, cartas, impresiones y apariciones por página, manteniendo referencias entre ellos. `app_settings` almacena la tasa USD/COP editable por el usuario, con valor inicial de 4.000. El agregado del dashboard convierte USD a COP con esta tasa y no mezcla monedas.

## Interfaz

Las vistas se describen con JavaFX FXML y comparten `theme.css`. Los colores de marca se centralizan en CSS. El dashboard consulta conteos y precios desde `DashboardRepository`; no contiene métricas de ejemplo. Permite editar la tasa USD/COP y la guarda en SQLite.

## Siguientes incrementos

1. Completar lecturas de actividad y distribución desde repositorios.
2. Procesamiento por página y revisión de resultados.
3. Proveedores desacoplados de catálogos/precios, inventario y exportación.

## Recepción manual de PDF

`UploadService` valida la extensión, tamaño, lectura y contenido del PDF con PDFBox. Al registrar el cargue, copia el original dentro del directorio local de datos, almacena metadatos y el hash SHA-256, y crea una fila `upload_cards` pendiente por página. El formulario permite arrastrar y soltar el PDF y mantiene el procesamiento del archivo fuera del hilo de JavaFX.


## OCR pipeline

`CardRecognitionService` owns PDF page rendering and delegates text extraction to `OcrEngine`. `TesseractCliOcrEngine` is the current adapter; its path, language, tessdata directory, and timeout are configurable. `OcrImageProcessor` prepares individual crops with grayscale conversion, contrast stretch, upscaling, thresholding, and inversion retries. `OcrRegion` stores normalized, overrideable coordinates. `CardCodeExtractor` parses Pokemon collector identifiers and Yu-Gi-Oh! set codes separately from numeric passcodes and performs digit substitutions only in numeric portions.

Each `PageAnalysis` retains per-region raw OCR, normalized text, confidence, a validation state, and a reason. Catalog matching is separate from OCR. A name match without a confirmed printing stays in review; no missing set/language is fabricated. Optional debug output is enabled with `STOQA_OCR_DEBUG_DIR` and includes the page, crops, region results, and normalized identifier. By default no debug images are persisted.

The current engine renders PDF pages at 360 DPI by default. This preserves fine print better than the former 240 DPI setting while avoiding a new native OpenCV/Tess4J runtime. Tesseract training data remains an external runtime requirement. Real-PDF integration tests are opt-in via `STOQA_TEST_POKEMON_PDF` and `STOQA_TEST_YUGIOH_PDF`.
