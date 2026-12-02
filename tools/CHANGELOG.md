# tools の変更履歴

版は `art/__init__.py` の `__version__`。生成器の出力 (見た目) が変わる変更をしたら上げて、ここに書く。
区切りでは `tools-vX.Y.Z` のタグを打つ。

- 見た目が変わる: マイナー版を上げる (0.1.0 → 0.2.0)
- 見た目が変わらない修正: パッチ版を上げる (0.1.0 → 0.1.1)

## 0.1.0 (2026-12-03)

- 版の管理を始めた (`pyproject.toml`・`requirements.lock`・この CHANGELOG)
- スタジオと CLI (matgen / weapongen / variants / texfx) で保存した PNG に来歴を埋め込む
  (生成器・パラメータ・ツールの版・git コミット)。同じ名前の .json も横に置く。読み出しは `art.provenance.read()`
