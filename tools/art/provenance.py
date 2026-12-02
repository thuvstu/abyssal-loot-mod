"""生成物の来歴 (どの版のツールで・どの設定で作ったか) を PNG に残す。

保存した PNG の tEXt チャンク "abyss:provenance" に JSON を書き込み、同じ名前の .json も横に置く。
読み出しは `read(path)`。ゲームに入るリソース (project.Writer 経由) には書かない:
コミットのたびにハッシュが変わり、差分検出 (--check) が壊れるため。
"""
from __future__ import annotations

import datetime
import functools
import json
import os
import subprocess

from PIL import Image
from PIL.PngImagePlugin import PngInfo

from . import __version__

KEY = "abyss:provenance"


@functools.lru_cache(maxsize=1)
def git_commit() -> str | None:
    """作業ツリーの HEAD (未コミットの変更があれば末尾に "+dirty")。git が無ければ None。"""
    here = os.path.dirname(os.path.abspath(__file__))
    try:
        head = subprocess.run(["git", "rev-parse", "--short=12", "HEAD"], cwd=here,
                              capture_output=True, text=True, timeout=5, check=True).stdout.strip()
        dirty = subprocess.run(["git", "status", "--porcelain", "--", "."], cwd=os.path.dirname(here),
                               capture_output=True, text=True, timeout=5).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return None
    return head + ("+dirty" if dirty else "")


def record(generator: str, params: dict) -> dict:
    return {
        "generator": generator,
        "params": params,
        "tools_version": __version__,
        "git_commit": git_commit(),
        "created": datetime.datetime.now().astimezone().isoformat(timespec="seconds"),
    }


def save_png(img: Image.Image, path: str, generator: str, params: dict, sidecar: bool = True) -> dict:
    """来歴付きで PNG を保存し、書いた来歴を返す。"""
    rec = record(generator, params)
    text = json.dumps(rec, ensure_ascii=False)
    info = PngInfo()
    info.add_itxt(KEY, text)  # iTXt: 日本語のパラメータもそのまま入る
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    img.save(path, "PNG", pnginfo=info)
    if sidecar:
        with open(os.path.splitext(path)[0] + ".json", "w", encoding="utf-8") as f:
            json.dump(rec, f, ensure_ascii=False, indent=2)
            f.write("\n")
    return rec


def read(path: str) -> dict | None:
    """PNG に埋め込んだ来歴。無ければ None。"""
    with Image.open(path) as im:
        text = im.text.get(KEY) if hasattr(im, "text") else None
    return json.loads(text) if text else None
