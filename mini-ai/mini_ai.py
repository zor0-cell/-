#!/usr/bin/env python3
"""
Мини-ИИ с нуля на Python + NumPy.

Та же модель, что и в браузерном приложении (index.html):
символьная языковая модель «эмбеддинги -> tanh -> softmax»,
обратное распространение ошибки и оптимизатор Adam написаны вручную.

Примеры:
    python mini_ai.py train --data names.txt --steps 5000 --out model.npz
    python mini_ai.py generate --model model.npz --count 10 --temperature 0.8
    python mini_ai.py generate --model model.npz --prompt "Ал"
"""
import argparse
import json
import sys

import numpy as np

PAD = "\n"


# ---------- 1. Токенизатор ----------
def build_vocab(text):
    chars = sorted(set(text) | {PAD}, key=lambda c: (c != PAD, c))
    return chars, {c: i for i, c in enumerate(chars)}


def contexts(ids, C, pad_id):
    """Для каждой позиции t: C предыдущих символов (не переходя через начало строки)."""
    X = np.full((len(ids), C), pad_id, dtype=np.int64)
    for t in range(len(ids)):
        for c in range(C - 1, -1, -1):
            p = t - (C - c)
            if p < 0:
                break
            X[t, c] = ids[p]
            if ids[p] == pad_id:
                break
    return X


# ---------- 2. Модель ----------
class MiniAI:
    def __init__(self, chars, context=6, embed=16, hidden=128, seed=42):
        rng = np.random.default_rng(seed)
        self.chars = list(chars)
        self.stoi = {c: i for i, c in enumerate(self.chars)}
        V, C, E, H = len(chars), context, embed, hidden
        self.C, self.E, self.H, self.V = C, E, H, V
        self.p = {
            "emb": rng.standard_normal((V, E)).astype(np.float32),
            "W1": (rng.standard_normal((C * E, H)) * (5 / 3) / np.sqrt(C * E)).astype(np.float32),
            "b1": np.zeros(H, np.float32),
            "W2": (rng.standard_normal((H, V)) * 0.1 / np.sqrt(H)).astype(np.float32),
            "b2": np.zeros(V, np.float32),
        }
        self.m = {k: np.zeros_like(v) for k, v in self.p.items()}
        self.v = {k: np.zeros_like(v) for k, v in self.p.items()}
        self.t = 0

    def n_params(self):
        return sum(v.size for v in self.p.values())

    def forward(self, X):
        p = self.p
        x = p["emb"][X].reshape(len(X), -1)          # (B, C*E)
        h = np.tanh(x @ p["W1"] + p["b1"])            # (B, H)
        logits = h @ p["W2"] + p["b2"]                # (B, V)
        logits -= logits.max(1, keepdims=True)
        probs = np.exp(logits)
        probs /= probs.sum(1, keepdims=True)
        return x, h, probs

    def loss(self, X, Y):
        _, _, probs = self.forward(X)
        return float(-np.log(probs[np.arange(len(Y)), Y] + 1e-12).mean())

    # ---------- 3. Шаг обучения ----------
    def train_step(self, X, Y, lr):
        p, B = self.p, len(X)
        x, h, probs = self.forward(X)
        loss = -np.log(probs[np.arange(B), Y] + 1e-12).mean()
        dl = probs.copy()
        dl[np.arange(B), Y] -= 1
        dl /= B
        g = {"W2": h.T @ dl, "b2": dl.sum(0)}
        dh = (dl @ p["W2"].T) * (1 - h ** 2)
        g["W1"], g["b1"] = x.T @ dh, dh.sum(0)
        dx = (dh @ p["W1"].T).reshape(B, self.C, self.E)
        g["emb"] = np.zeros_like(p["emb"])
        np.add.at(g["emb"], X, dx)
        # обрезка градиента + Adam
        norm = np.sqrt(sum(float((v ** 2).sum()) for v in g.values()))
        clip = 5 / norm if norm > 5 else 1.0
        self.t += 1
        b1, b2 = 0.9, 0.999
        for k in p:
            gk = g[k] * clip
            self.m[k] = b1 * self.m[k] + (1 - b1) * gk
            self.v[k] = b2 * self.v[k] + (1 - b2) * gk ** 2
            mh = self.m[k] / (1 - b1 ** self.t)
            vh = self.v[k] / (1 - b2 ** self.t)
            p[k] -= (lr * mh / (np.sqrt(vh) + 1e-8)).astype(np.float32)
        return float(loss)

    # ---------- 4. Генерация ----------
    def predict(self, prompt):
        pad = self.stoi[PAD]
        tail = [self.stoi.get(c, pad) for c in prompt][-self.C:]
        ctx = [pad] * (self.C - len(tail)) + tail
        return self.forward(np.array([ctx]))[2][0]

    def generate(self, prompt="", max_len=100, temperature=1.0, stop_at_newline=True, rng=None):
        rng = rng or np.random.default_rng()
        text = prompt
        for _ in range(max_len):
            q = self.predict(text) ** (1 / max(temperature, 0.05))
            q /= q.sum()
            ch = self.chars[rng.choice(len(q), p=q)]
            if ch == PAD and stop_at_newline:
                break
            text += ch
        return text

    # ---------- 5. Сохранение ----------
    def save(self, path):
        meta = json.dumps({"chars": self.chars, "C": self.C, "E": self.E, "H": self.H})
        np.savez(path, meta=np.array(meta), **self.p)

    @classmethod
    def load(cls, path):
        d = np.load(path)
        meta = json.loads(str(d["meta"]))
        m = cls(meta["chars"], meta["C"], meta["E"], meta["H"])
        for k in m.p:
            m.p[k] = d[k]
        return m


def main():
    ap = argparse.ArgumentParser(description="Мини-ИИ с нуля")
    sub = ap.add_subparsers(dest="cmd", required=True)
    tr = sub.add_parser("train", help="обучить модель на текстовом файле")
    tr.add_argument("--data", required=True, help="текстовый файл (UTF-8), например одно имя на строку")
    tr.add_argument("--out", default="model.npz")
    tr.add_argument("--context", type=int, default=6)
    tr.add_argument("--embed", type=int, default=16)
    tr.add_argument("--hidden", type=int, default=128)
    tr.add_argument("--steps", type=int, default=5000)
    tr.add_argument("--batch", type=int, default=64)
    tr.add_argument("--lr", type=float, default=0.003)
    tr.add_argument("--seed", type=int, default=42)
    ge = sub.add_parser("generate", help="сгенерировать текст обученной моделью")
    ge.add_argument("--model", default="model.npz")
    ge.add_argument("--prompt", default="")
    ge.add_argument("--count", type=int, default=5)
    ge.add_argument("--max-len", type=int, default=100)
    ge.add_argument("--temperature", type=float, default=0.8)
    ge.add_argument("--no-stop", action="store_true", help="не останавливаться на конце строки")
    a = ap.parse_args()

    if a.cmd == "train":
        text = open(a.data, encoding="utf-8").read()
        lines = [l for l in text.split("\n") if l.strip()]
        rng = np.random.default_rng(a.seed)
        rng.shuffle(lines)
        n_val = max(1, len(lines) // 10)
        train_text = "\n".join(lines[n_val:]) + "\n"
        val_text = "\n".join(lines[:n_val]) + "\n"
        chars, stoi = build_vocab(text)
        model = MiniAI(chars, a.context, a.embed, a.hidden, a.seed)
        enc = lambda s: np.array([stoi[c] for c in s])
        Xtr, Ytr = contexts(enc(train_text), a.context, stoi[PAD]), enc(train_text)
        Xva, Yva = contexts(enc(val_text), a.context, stoi[PAD]), enc(val_text)
        print(f"Словарь: {len(chars)} символов, параметров: {model.n_params():,}")
        print(f"Начальная потеря: {model.loss(Xva, Yva):.3f} (случайное угадывание = {np.log(len(chars)):.3f})")
        for step in range(1, a.steps + 1):
            idx = rng.integers(0, len(Xtr), a.batch)
            loss = model.train_step(Xtr[idx], Ytr[idx], a.lr)
            if step % max(1, a.steps // 10) == 0 or step == a.steps:
                print(f"шаг {step:6d}  обучение {loss:.3f}  проверка {model.loss(Xva, Yva):.3f}")
        model.save(a.out)
        print(f"Модель сохранена в {a.out}. Примеры:")
        for _ in range(5):
            print("  " + model.generate(temperature=0.8, rng=rng))
    else:
        model = MiniAI.load(a.model)
        for _ in range(a.count):
            print(model.generate(a.prompt, a.max_len, a.temperature, not a.no_stop))


if __name__ == "__main__":
    sys.exit(main())
