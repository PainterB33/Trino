# Data Card · Trino (versión preliminar)

> Estado: en construcción durante F0. La versión completa con todas las cifras
> finales se entrega en T0.12. Esta versión anticipada documenta la exclusión
> de `yebela1` decidida en T0.5.

## Origen de los datos

- **BirdSet, configuración NES** (Hugging Face, `DBD-research-group/BirdSet`,
  rama `data`, revisión `806ed2cda4ddcbe6efa194ccafff930aa0e557ce`):
  grabaciones focales de xeno-canto de la región Colombia–Costa Rica, con
  licencia y autor por grabación. Licencia del dataset: CC-BY-NC-4.0.
  Cómo se carga: `docs/decisions/birdset-loading.md`.
- **ESC-50** (GitHub, `karolpiczak/ESC-50`) y **MUSAN** (OpenSLR SLR17 /
  espejo `FluidInference/musan`): negativos, se incorporan en T0.9.

## Procesamiento aplicado

- Se omiten las grabaciones con licencia ND (no hubo ninguna en NES train) y
  las grabaciones sin autor (`recordist` vacío: 185 filas, de las cuales 184
  son de `yebela1`).
- Particiones sin fuga por autor/grabación (semilla 42): T0.7.
- Ventanas de 5 s centradas en eventos detectados: T0.8.

## Exclusión de `yebela1` (decisión de Thomas, T0.5)

`yebela1` (Yellow-bellied Elaenia) tenía 195 grabaciones en la metadata de
NES, pero 184 no tienen autor registrado en BirdSet. Tras el filtro de
grabaciones sin autor quedan solo 11, por debajo de `min_recordings: 80`.

Decisión: **la especie queda fuera del álbum**. N = 61, no 62 como sugería el
Anexo A de la guía de desarrollo (que cuenta grabaciones sin filtrar). Se
optó por no extender el proyecto para recuperar autores vía la API de
xeno-canto. `yebela1` figura en `out_of_album_codes` y puede evaluarse como
«otra ave» informativa.

## Cifras (a fecha de T0.5, sobre metadata de train NES)

- Grabaciones de entrada: 16.116
- Descartadas por licencia ND: 0
- Descartadas por falta de autor: 185
- Grabaciones conservadas: 15.931
- Especies con datos tras filtros: 89 (incluidas fuera de álbum y ampliación)
