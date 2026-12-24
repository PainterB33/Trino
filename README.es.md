# Trino

[![Android CI](https://github.com/PainterB33/Trino/actions/workflows/android.yml/badge.svg)](https://github.com/PainterB33/Trino/actions/workflows/android.yml)
[![ML CI](https://github.com/PainterB33/Trino/actions/workflows/ml.yml/badge.svg)](https://github.com/PainterB33/Trino/actions/workflows/ml.yml)
[![License: PolyForm Noncommercial 1.0.0](https://img.shields.io/badge/license-PolyForm%20Noncommercial%201.0.0-blue)](LICENSE)
[![EN](https://img.shields.io/badge/lang-EN-yellow)](README.md)

Trino es una app Android que identifica especies de aves por su canto usando un
modelo de machine learning que corre enteramente en el dispositivo, sin
internet, y colecciona cada identificación confirmada en un álbum tipo guía de
campo. Es un proyecto de portafolio y educativo: **solo para uso no comercial**
(ver [LICENSE](LICENSE)).

**Idiomas:** [English](README.md) · [Español](README.es.md) ·
**Sitio:** <https://painterb33.github.io/Trino/> ·
**Releases:** <https://github.com/PainterB33/Trino/releases>

## Demo

Video completo y todas las capturas en el [sitio del proyecto](https://painterb33.github.io/Trino/).
El video se distribuye como asset del GitHub Release (supera el límite de
tamaño del repo, así que no se commitea).

<p align="center">
  <img src="site/assets/shot-1.webp" width="220" alt="Pantalla de escucha">
  <img src="site/assets/shot-3.webp" width="220" alt="Álbum de especies">
  <img src="site/assets/shot-4.webp" width="220" alt="Detalle de especie">
</p>

*Escucha, álbum y detalle de especie. El sitio tiene el set completo más el
video de demostración.*

## Qué hace

- **Escuchar.** Apunta el teléfono a un ave que canta. Trino analiza ventanas
  de audio de 5 segundos en tiempo real, muestra un espectrograma en vivo y
  devuelve la especie más probable con confianza calibrada, o una respuesta
  honesta de "no estoy seguro" / "no es un ave" para voz, música y ruido.
- **Álbum.** Cada identificación confirmada se convierte en una ficha de
  descubrimiento con foto de la especie, nombres en inglés y español, un canto
  de muestra y créditos completos. El álbum cubre 61 especies.
- **Subir archivo.** Analiza un archivo de audio del dispositivo en lugar del
  micrófono.
- **Modo demo.** Un álbum completamente separado y sembrado para probar la app
  sin tocar datos reales.
- **Cuenta (opcional).** Inicio de sesión con correo/contraseña o Google
  sincroniza el álbum y el registro de escuchas a Firestore; todo funciona sin
  cuenta.
- **Privado por construcción.** El audio nunca sale del teléfono: la
  inferencia corre en el dispositivo y la sincronización solo transporta
  metadatos (código de especie, confianza, marcas de tiempo). Sin anuncios, sin
  rastreadores, sin analítica.

## Arquitectura

Dos módulos Gradle más un pipeline de ML en Python y un sitio estático:

```
┌────────────────────────────── app/ (Android) ──────────────────────────────┐
│                                                                            │
│  :app  (plataforma)             :core  (Kotlin puro/JVM, sin imports       │
│  ├─ ui/     pantallas Compose   │   de Android)                            │
│  ├─ audio/   captura, buffer,   ├─ modelos de dominio, RecognitionPolicy,  │
│  │          remuestreo, espec.  │   ConfirmDiscovery, AlbumSpec            │
│  ├─ data/   Room, Firestore,    ├─ interfaces de repositorio y clasificador│
│  │          Auth, sync (WorkMgr)└─ probado en CI sin dispositivo            │
│  └─ inference/ OrtClassifier (ONNX Runtime, CPU)                           │
└────────────────────────────────────────────────────────────────────────────┘
        │ model.onnx + model_meta.json (assets, Git LFS)
        ▼
┌────────────────────────────── ml/ (Python) ────────────────────────────────┐
│  trino-ml: fetch → manifest → splits → windows → negatives → field →      │
│  lock → pull → train → calibrate → evaluate → export → import-run          │
└────────────────────────────────────────────────────────────────────────────┘
        │
        ▼
   site/  página estática bilingüe → GitHub Pages (solo despliega desde main)
```

Detalle completo: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) ·
Decisiones de diseño: [docs/adr/](docs/adr/) (ADR-001 … ADR-005)

## Stack tecnológico

### App Android (`app/`)

| Componente | Versión | Fuente |
| --- | --- | --- |
| Lenguaje | Kotlin 2.2.10 | `app/gradle/libs.versions.toml` |
| Android Gradle Plugin | 9.2.1 | `app/gradle/libs.versions.toml` |
| compileSdk / minSdk / targetSdk | 36 / 26 / 36 | `app/app/build.gradle.kts` |
| UI | Jetpack Compose (BOM 2026.02.01), Navigation Compose 2.9.1 | `libs.versions.toml` |
| Async | Coroutines 1.11.0, StateFlow | `libs.versions.toml` |
| DI | Hilt 2.61 (KSP) | `libs.versions.toml` |
| BD local | Room 2.8.5 | `libs.versions.toml` |
| Ajustes | DataStore 1.3.0 | `libs.versions.toml` |
| Background | WorkManager 2.11.2 + Hilt Work 1.3.0 | `libs.versions.toml` |
| Inferencia | ONNX Runtime Android 1.32.0 | `libs.versions.toml` |
| Backend | Firebase BOM 35.2.0 (Auth 24.2.0, Firestore 27.2.0), Google Services 4.6.0 | `libs.versions.toml` |
| Login | Credential Manager 1.6.0, Google ID 1.2.0 | `libs.versions.toml` |
| Calidad | ktlint plugin 14.2.0, detekt 1.23.8, tests JVM (JUnit 4, Robolectric) | `libs.versions.toml` |

### Pipeline de ML (`ml/`)

Python ≥ 3.11, empaquetado como `trino-ml` (`ml/pyproject.toml`, `uv.lock`):

| Área | Paquetes |
| --- | --- |
| Datos | numpy ≥2.0, pandas ≥2.2, pyarrow ≥17, soundfile ≥0.12, scipy ≥1.14 |
| Validación | pydantic ≥2.10, pydantic-settings ≥2.7, PyYAML ≥6.0, typer ≥0.15 |
| Hub | huggingface-hub ≥1.33, hf-xet ≥1.1 |
| Entrenamiento (`[train]`) | torch ≥2.4, timm ≥1.0, onnx ≥1.17, onnxscript ≥0.7, onnxruntime ≥1.20, matplotlib ≥3.8 |
| Dev (`[dev]`) | pytest 9.2.0, ruff 0.17.6, pre-commit 4.7.0, torchaudio ≥2.9 |

### Sitio (`site/`)

HTML/CSS/JS estático sin framework, sin peticiones a terceros, CSP en una
etiqueta `<meta>`. Validado con `html-validate` y un chequeador de enlaces
propio; se despliega a GitHub Pages con `.github/workflows/site.yml`.

## Patrones de diseño

| Patrón | Dónde |
| --- | --- |
| UDF / MVVM con `StateFlow` | `ui/` — un ViewModel por pantalla exponiendo estado inmutable |
| Repository | `data/` — `AlbumRepository`, `ListeningRepository` ocultan Room/Firestore tras interfaces declaradas en `:core` |
| Use Case | `:core` — `ConfirmDiscovery`, `RecognitionPolicy`, `ComputeDashboard` (dormido, ver IDEAS) |
| Strategy | Interfaz `Classifier` con `OrtClassifier` (ONNX) como implementación en el dispositivo |
| Adapter / Mapper | `data/` — entidades Room ↔ modelos de dominio, documentos Firestore ↔ filas |
| Inyección de dependencias | Módulos Hilt en `di/`; `Clock` y `Classifier` inyectados para testeabilidad |
| Observer con Flow | captura de audio → buffer circular → inferencia como `Flow`s fríos recolectados por ViewModels |
| Tipos sellados | `RecognitionResult` (Accepted / Uncertain / NotBird), `AuthError`, estados de sync |
| Frontera transaccional | confirmación de descubrimiento + inserción de escucha en una transacción Room antes de animar |

## El modelo

El reconocedor es una red neuronal entrenada para identificar aves por su
canto. El audio se convierte en un **espectrograma log-mel** (una imagen de
128 bandas frecuencia-tiempo) con un front-end integrado en el propio modelo
exportado, así que el preprocessing en entrenamiento y en el teléfono es
idéntico. La red produce 62 logits: 61 especies más una clase `no_bird`, y una
política calibrada (softmax con temperatura + umbral τ) decide entre aceptar,
incertidumbre o no-es-un-ave. Las mismas matemáticas corren en PyTorch durante
el entrenamiento y en ONNX Runtime en el teléfono.

Se entrenaron y compararon tres candidatos; las cifras son la evaluación final
de una sola pasada desde `ml/results/*/metrics.json` (nada estimado):

| Candidato | Top-1 focal | Top-3 focal | F1 focal | Top-3 campo | Falsa acept. |
| --- | --- | --- | --- | --- | --- |
| Baseline (stats log-mel + regresión logística) | 39.9% | 60.7% | 0.370 | 36.2% | 5.6% |
| CNN (~1.2M params, desde cero) | 29.9% | 48.6% | 0.280 | 32.5% | 4.8% |
| **EfficientNet-B0 (transfer learning, exp-04)** | **84.7%** | **91.8%** | **0.834** | **59.8%** | **5.4%** |

- **Test focal**: 1,963 ventanas de aves apartadas — la cota optimista.
- **Campo**: 1,615 segmentos de paisajes sonoros reales con varias aves y
  ruido — la condición realista de campo. Ver `docs/MODEL_REPORT.md` para el
  análisis de la brecha.
- **Falsa aceptación**: proporción de 628 sonidos que no son aves (ESC-50,
  música y voz de MUSAN, sintéticos) aceptados erróneamente como ave. La
  puerta era ≤10%; se midió 5.4%.
- **Calibración**: temperatura T = 0.753, umbral τ = 0.458, ECE = 0.015,
  cobertura de aves bajo la política = 90.1%.
- **En el dispositivo**: paridad top-1 del 100% vs PC en 100 clips dorados
  (`docs/evidence/parity_check.md`); inferencia p95 = 304.8 ms sobre 201
  inferencias (`docs/evidence/latency.md`); acierto top-3 reproduciendo por
  parlante = 73.9% (`docs/evidence/speaker_test.md`).

Documento completo: [docs/MODEL_CARD.md](docs/MODEL_CARD.md) ·
[docs/MODEL_REPORT.md](docs/MODEL_REPORT.md) ·
[docs/DATA_CARD.md](docs/DATA_CARD.md)

## Datos y artefactos del modelo

Los datasets públicos se combinan en un único conjunto de entrenamiento
compacto: ~3 GB de ventanas FLAC de 5 segundos más tablas Parquet,
versionado en un repositorio privado de datasets de Hugging Face
(`trino-data`) con un archivo de bloqueo de manifiestos
(`ml/data_manifests/`). Los entrenamientos, checkpoints, métricas e
informes de evaluación viven en un segundo repositorio privado
(`trino-runs`). El `model.onnx` + `model_meta.json` exportados viajan
dentro de la app vía Git LFS. Todo es reproducible desde una máquina
limpia: `trino-ml data pull` restaura el dataset bloqueado y el
entrenamiento usa una semilla fija (42).

## Limitaciones conocidas

- El álbum cubre **61 especies**; otras aves se responden como "otras aves" o
  se rechazan. Ampliar el álbum es trabajo futuro ([docs/IDEAS.md](docs/IDEAS.md)).
- La precisión de campo (59.8% top-3 en paisajes sonoros) está bien por debajo
  de la focal — los hábitats reales son más difíciles que las grabaciones
  limpias. La brecha está documentada, no escondida.
- Reproducir por parlante y micrófonos baratos degradan el reconocimiento
  (73.9% top-3 por parlante vs ~92% top-3 focal).
- La voz y la música pueden producir alguna falsa aceptación ocasional; el
  umbral calibrado la mantiene rara pero no en cero.
- No hay versión iOS; la app apunta solo a Android.

## Reproducir el proyecto

### Datos (`ml/`, `trino-ml`)

```bash
cd ml
uv sync --extra train --extra dev        # o: pip install -e ".[train,dev]"
cp .env.example .env                     # HF_TOKEN, HF_DATA_REPO, HF_RUNS_REPO
trino-ml data pull                       # descarga el dataset compacto (~3 GB)
trino-ml data status                     # verifica manifiestos y locks
```

Pipeline: `data fetch-birdset` → `manifest` → `splits` → `windows` →
`negatives` → `field` → `samples` → `lock`. Los splits están fijados por
manifiesto y auditados contra fuga de datos (`audit-splits` debe dar 0).

### Entrenar, calibrar, evaluar, exportar

```bash
trino-ml train --config configs/train.yaml     # escribe runs/{run_id}/ en trino-runs
trino-ml calibrate <run_id>                    # temperatura + tau solo en validación
trino-ml evaluate <run_id>                     # métricas focal/campo/rechazo de una pasada
trino-ml export <run_id>                       # model.onnx + model_meta.json
trino-ml import-run <bundle.zip>               # lleva los artefactos a los assets de la app
```

### App Android

```bash
git lfs install                               # requerido: model.onnx (~20 MB) está en LFS
cd app && ./gradlew assembleDebug             # Windows: gradlew.bat
./gradlew ktlintCheck detekt test             # puertas de calidad
```

APK de release: ver [scripts/release.md](scripts/release.md) (la config de
firma vive fuera del repo).

### Sitio

```bash
cd site && npm install && npm run validate    # html-validate + chequeo de enlaces
```

Se despliega automáticamente a GitHub Pages al hacer push a `main` (cambios en
`site/**`).

## Seguridad y privacidad

- Permisos: `RECORD_AUDIO` (en tiempo de ejecución), `INTERNET`,
  `ACCESS_NETWORK_STATE` y `ACCESS_COARSE_LOCATION` opcional (redondeada a
  ~1 km, apagada por defecto).
- **El audio nunca sale del dispositivo.** La inferencia es en el dispositivo
  (ONNX Runtime); la sincronización solo sube metadatos permitidos por
  `app/firebase/firestore.rules`. No hay Firebase Storage, ni SDK de
  analítica, ni peticiones a terceros ni en la app ni en el sitio.
- `allowBackup=false`, tráfico en claro deshabilitado, R8 con reglas de
  conservación para ONNX Runtime, logs de release sin datos personales.
- Las reglas de Firestore niegan todo por defecto y tienen lista blanca de
  campos, tipos y rangos bajo `users/{uid}/...`; sus pruebas corren en el CI
  (`.github/workflows/rules.yml`).
- Los secretos no entran al repo: gitleaks en pre-commit y CI;
  `google-services.json`, keystores y `.env` están ignorados por git.

## Créditos y licencias

El código es [PolyForm Noncommercial 1.0.0](LICENSE). La atribución completa de
datasets, fotos, cantos de muestra, fuentes, íconos y pesos preentrenados está
en [CREDITS.md](CREDITS.md); los créditos por especie viajan dentro de la app.
Fuentes principales: [BirdSet](https://github.com/DBD-research-group/BirdSet)
(paisajes sonoros NES y grabaciones focales vía Xeno-Canto/iNaturalist),
[ESC-50](https://github.com/karolpiczak/ESC-50),
[MUSAN](https://www.openslr.org/17/), pesos preentrenados de ImageNet vía
[timm](https://github.com/huggingface/pytorch-image-models).

## Estructura del repo

```
app/            App Android (:app plataforma + :core dominio Kotlin puro)
ml/             Pipeline Python trino-ml (datos, train, evaluate, export)
site/           Página estática bilingüe → GitHub Pages
docs/           DATA_CARD, MODEL_CARD, MODEL_REPORT, IDEAS, ARCHITECTURE,
                adr/ (ADR-001…005), evidence/ (logs de pruebas y checklists)
scripts/        release.md y scripts auxiliares
.github/        Workflows de CI (ml, android, rules, secrets, site) + Dependabot
```

## Evidencias

Cada regla de negocio y requisito no funcional tiene un archivo que lo
demuestra: índice en [docs/evidence/README.md](docs/evidence/README.md).
Destacados: paridad 100%, latencia p95 304.8 ms, pruebas de modo avión y cierre
forzado aprobadas, accesibilidad aprobada, chequeo de tamaño pendiente del
build de release firmado.

## Trabajo futuro

Ideas dejadas fuera deliberadamente de esta versión (pantalla de historial,
gráficos del dashboard, ubicación aproximada, compartir ficha, ampliación del
álbum) están documentadas en [docs/IDEAS.md](docs/IDEAS.md).
