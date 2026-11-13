"""Full fine-tune of FunctionGemma 270M (ES+EN router) on Apple Silicon.

Completion-only loss: the model learns the JSON answer, not the prompt.
Run: .venv/bin/python training/train.py [--epochs 3]
"""

import argparse
import json
import math
import time
from pathlib import Path

import torch
from torch.utils.data import DataLoader, Dataset
from transformers import AutoModelForCausalLM, AutoTokenizer

ROOT = Path(__file__).parent.parent
BASE = ROOT / "models" / "base_text"
OUT = ROOT / "models" / "merged"
MAX_LEN = 128


class Rows(Dataset):
    def __init__(self, path, tok):
        self.rows = [json.loads(line) for line in path.open(encoding="utf-8")]
        self.tok = tok

    def __len__(self):
        return len(self.rows)

    def __getitem__(self, i):
        row = self.rows[i]
        prompt = self.tok.apply_chat_template(
            row["messages"], tokenize=False, add_generation_prompt=True
        )
        answer = row["completion"] + "<end_of_turn>"
        prompt_ids = self.tok(prompt, add_special_tokens=False)["input_ids"]
        answer_ids = self.tok(answer, add_special_tokens=False)["input_ids"]
        ids = (prompt_ids + answer_ids)[:MAX_LEN]
        labels = ([-100] * len(prompt_ids) + answer_ids)[:MAX_LEN]
        return torch.tensor(ids), torch.tensor(labels)


def collate(batch, pad_id):
    width = max(len(ids) for ids, _ in batch)
    input_ids, labels = [], []
    for ids, lbl in batch:
        pad = width - len(ids)
        input_ids.append(torch.cat([ids, torch.full((pad,), pad_id)]))
        labels.append(torch.cat([lbl, torch.full((pad,), -100)]))
    input_ids = torch.stack(input_ids)
    return {
        "input_ids": input_ids,
        "attention_mask": (input_ids != pad_id).long(),
        "labels": torch.stack(labels),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--epochs", type=int, default=3)
    ap.add_argument("--batch", type=int, default=4)
    ap.add_argument("--accum", type=int, default=4)
    ap.add_argument("--lr", type=float, default=1e-4)
    args = ap.parse_args()

    device = "mps" if torch.backends.mps.is_available() else "cpu"
    tok = AutoTokenizer.from_pretrained(BASE)
    print(f"tokenizer ok pad={tok.pad_token_id}", flush=True)
    dtype = torch.bfloat16 if device == "mps" else torch.float32
    model = AutoModelForCausalLM.from_pretrained(BASE, dtype=dtype).to(device)
    print(f"model ok {dtype}", flush=True)
    model.train()

    data = Rows(ROOT / "training" / "dataset.jsonl", tok)
    print(f"rows {len(data)}", flush=True)
    loader = DataLoader(
        data, batch_size=args.batch, shuffle=True, collate_fn=lambda b: collate(b, tok.pad_token_id)
    )
    steps = math.ceil(len(loader) / args.accum) * args.epochs
    opt = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=0.01)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=args.lr, total_steps=steps)
    print(f"device={device} rows={len(data)} steps={steps}")

    step, done, started, running = 0, 0, time.time(), 0.0
    for epoch in range(args.epochs):
        for batch in loader:
            batch = {k: v.to(device) for k, v in batch.items()}
            loss = model(**batch).loss
            (loss / args.accum).backward()
            running += loss.item()
            done += 1
            if done % args.accum == 0:
                torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
                opt.step()
                sched.step()
                opt.zero_grad(set_to_none=True)
                step += 1
                if step % 20 == 0 or step <= 3:
                    rate = done / (time.time() - started)
                    print(
                        f"epoch {epoch + 1} step {step}/{steps} loss {running / (20 * args.accum):.4f} "
                        f"{rate:.1f} rows/s eta {int((steps - step) * args.accum / rate)}s",
                        flush=True,
                    )
                    running = 0.0
    model.save_pretrained(OUT)
    tok.save_pretrained(OUT)
    print(f"saved {OUT}")


if __name__ == "__main__":
    main()
