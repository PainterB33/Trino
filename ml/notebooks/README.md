# Notebooks

Colab notebooks for the Trino ML pipeline. There are exactly three in the whole
project, and they contain no logic: each one only runs `trino-ml ...` commands
from the repo.

| File | Purpose | Machine | Tasks |
| --- | --- | --- | --- |
| `01_dataset.ipynb` | Download and prepare data, upload to `trino-data` | CPU | T0.5 to T0.11 |
| `02_train.ipynb` | Train baseline and models, save to `trino-runs` | GPU T4 | T1.4 to T1.7 |
| `03_evaluate_export.ipynb` | Final evaluation and on-device export | GPU T4 | T1.8 and T1.9 |

Each notebook is created by the first task that needs it. Steps are numbered,
each runs a single `trino-ml` command, and data commands support `--smoke` for a
quick end-to-end check before the full run.

Colab safety rules (learned the hard way):

- Always run the setup cell (`%cd /content` before `rm -rf /content/trino`) so
  the shell never deletes its own working directory.
- Never choose "Disconnect and delete runtime" while `/content/raw` or
  `/content/compact` hold resumable progress; re-run setup cells instead.
- Run `--smoke` before any long job, and keep long jobs resumable via
  checkpoints on disk.
