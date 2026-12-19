"""Classification metrics shared by baseline and neural models.

Metrics are computed on the N+1 classes (species + no_bird); the official
focal/field/rejection definitions live in the one-shot test evaluation.
"""

import numpy as np
from sklearn.metrics import f1_score


def classification_metrics(y_true: np.ndarray, probs: np.ndarray) -> dict[str, float]:
    """Top-1, top-3 and macro F1 from predicted probabilities [n, n_classes]."""
    y_true = np.asarray(y_true)
    pred = probs.argmax(axis=1)
    top1 = float(np.mean(pred == y_true))
    k = min(3, probs.shape[1])
    top3_idx = np.argsort(probs, axis=1)[:, -k:]
    top3 = float(np.mean([y in row for y, row in zip(y_true, top3_idx, strict=True)]))
    f1 = float(f1_score(y_true, pred, average="macro", zero_division=0))
    return {"top1": top1, "top3": top3, "f1_macro": f1}
