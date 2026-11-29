#!/usr/bin/env python3
"""Makes the language model for TsBoard "Smart next-word prediction".
Writes lm-model/model.onnx (int8) and lm-model/tokenizer.json.
  pip install torch transformers onnx onnxscript onnxruntime
  python3 tools/make-lm-model.py [distilgpt2|gpt2]
"""
import os, shutil, sys
import torch
from transformers import AutoTokenizer, GPT2LMHeadModel

name = sys.argv[1] if len(sys.argv) > 1 else "distilgpt2"
out = "lm-model"
shutil.rmtree(out, ignore_errors=True)
os.makedirs(out)

model = GPT2LMHeadModel.from_pretrained(name, attn_implementation="eager").eval()

class Wrapper(torch.nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m
    def forward(self, input_ids):
        n = input_ids.shape[1]
        mask = torch.triu(torch.full((n, n), torch.finfo(torch.float32).min), diagonal=1)[None, None]
        return self.m(input_ids=input_ids, attention_mask=mask, use_cache=False).logits

raw = os.path.join(out, "raw.onnx")
dummy = torch.tensor([[464, 3290, 318, 287, 262]], dtype=torch.long)
kwargs = dict(input_names=["input_ids"], output_names=["logits"],
              dynamic_axes={"input_ids": {0: "batch", 1: "seq"}, "logits": {0: "batch", 1: "seq"}},
              opset_version=17)
try:
    torch.onnx.export(Wrapper(model), (dummy,), raw, dynamo=False, **kwargs)
except TypeError:
    torch.onnx.export(Wrapper(model), (dummy,), raw, **kwargs)

dst = os.path.join(out, "model.onnx")
try:
    from onnxruntime.quantization import QuantType, quantize_dynamic
    quantize_dynamic(raw, dst, weight_type=QuantType.QInt8)
except Exception as e:
    print("quantization failed, using full size model:", e)
    shutil.copy(raw, dst)
os.remove(raw)
for f in os.listdir(out):
    if f.endswith(".data"): os.remove(os.path.join(out, f))

tok = AutoTokenizer.from_pretrained(name)
tmp = os.path.join(out, "tok")
tok.save_pretrained(tmp)
shutil.copy(os.path.join(tmp, "tokenizer.json"), os.path.join(out, "tokenizer.json"))
shutil.rmtree(tmp)
for f in ("model.onnx", "tokenizer.json"):
    print(f, round(os.path.getsize(os.path.join(out, f)) / 1048576, 1), "MB")
