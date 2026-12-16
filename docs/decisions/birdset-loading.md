# Cómo se carga BirdSet (decisión de T0.5)

Fecha de consulta: 2026-12-16.

## Qué hay en Hugging Face

El repo `DBD-research-group/BirdSet` (dataset, licencia CC-BY-NC-4.0) tiene dos
ramas relevantes:

- `main`: solo contiene el script de carga `BirdSet.py`, `classes.py`,
  `descriptions.py` y el README. **No hay datos en main.**
- `data`: los archivos reales (516 archivos). Ahí vive NES en
  `NES/` (26 archivos).

## Por qué NO se usa `datasets` ni `trust_remote_code`

1. El dataset es de los "script datasets": todo el contenido útil está en
   `BirdSet.py`, que se ejecuta como código remoto.
2. La propia web de Hugging Face ya no sirve el dataset: responde
   `Dataset scripts are no longer supported, but found BirdSet.py`. La nota
   del dataset card dice que BirdSet soporta `datasets<=3.6.0` y Colab trae
   `datasets==5.0.1`. El plan A de la guía (datasets 2.x + trust_remote_code)
   es inviable sin forzar un downgrade de `datasets` en Colab, lo que puede
   romper otras cosas preinstaladas.
3. Regla del proyecto: nunca se ejecuta código remoto sin fijar la revisión.
   Descargar archivos concretos por sha es más seguro y auditable que ejecutar
   un script entero.

## Qué hace realmente BirdSet.py (leído completo antes de decidir)

- Base URL: `https://huggingface.co/datasets/DBD-research-group/BirdSet/resolve/data`.
- Para la config `NES` (sin sufijos) descarga:
  - `NES_metadata_train.parquet`, `NES_metadata_test.parquet`,
    `NES_metadata_test_5s.parquet` (los metadatos son pequeños: 0,17 / 0,17 /
    3,0 MB).
  - Audio en shards `tar.gz`: 13 de train (~1,07 GB c/u), 8 de test
    (~0,05–0,26 GB c/u) y 1 de test5s (1,06 GB). Total NES ≈ 16,3 GB.
- Descomprime cada tar.gz en una carpeta plana (un `.ogg` por grabación,
  32 kHz mono) y empareja cada audio con su fila de metadata por nombre de
  archivo.
- Columnas de metadata (verificadas leyendo `NES_metadata_train.parquet`):
  `filepath`, `start_time`, `end_time`, `low_freq`, `high_freq`, `lat`,
  `long`, `length` (duración en s), `call_type`, `sex`, `license`,
  `local_time`, `ebird_code`, `ebird_code_multilabel`,
  `ebird_code_secondary`, `quality`, `microphone`, `source`, `detected_events`
  (pares [inicio, fin] en s, de bambird), `event_cluster`, `peaks`,
  `recordist`, `order`, `species_group`, `genus`.
- `test_5s` es para paisajes sonoros: en el script `ebird_code` sale `None`,
  las etiquetas multilabel vienen en `ebird_code_multilabel`. Se usará en T0.10.
- Revisión fijada en `sources.yaml`: `806ed2cda4ddcbe6efa194ccafff930aa0e557ce`
  (head de la rama `data` el 2026-12-16).

## Decisión

Plan B: descarga directa de archivos con `huggingface_hub.hf_hub_download`
(revisión fijada por sha), sin ejecutar código remoto. El comando
`trino-ml data fetch-birdset` baja los 3 parquet de metadata y los 22 shards
de audio a `/content/raw/birdset/NES/`; con `--smoke` baja solo los metadata y
el primer shard de train (~1,1 GB). La extracción de los tar.gz se hará bajo
demanda en la tarea que la necesite (T0.8), no en la descarga.

`trino-ml data manifest` solo necesita `NES_metadata_train.parquet`
(3 MB): el manifiesto se puede construir completo aunque el audio no esté.

## Exclusión de `yebela1` (decisión de Thomas, T0.5)

Al construir el manifiesto con los filtros de la guía (sin licencia ND, sin
autor), `yebela1` quedó con solo 11 grabaciones de sus 195 en la metadata de
NES: 184 no tienen `recordist`. Como quedan bajo `min_recordings: 80`, la
especie queda fuera del álbum y **N = 61** (no 62 como sugería el Anexo A, que
cuenta grabaciones sin filtrar). Se prefirió no extender el proyecto para
recuperar autores vía la API de xeno-canto. `yebela1` pasa a
`out_of_album_codes` en `species.yaml` y puede servir como «otra ave»
informativa. Detalle completo en `docs/DATA_CARD.md`.
