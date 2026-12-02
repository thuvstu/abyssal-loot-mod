"""Abyssal Loot のアセット生成ライブラリ (テクスチャ / 3D モデル)。

- core.py      : 色・描画の共通ユーティリティ
- materials.py : マテリアル定義 (鋼・金・木・革・布・水晶 ...) と面の塗り分け
- boxmodel.py  : 箱モデル (MC elements JSON) の構築・UV 割当・テクスチャ生成・プレビュー描画
- shapes.py    : 武器 / 防具 / 素材の立体形状定義
- icons.py     : 2D アイコン (消耗品・欠片など)
- entities.py  : 深淵MOB のテクスチャ
"""

__version__ = "0.1.0"  # 変更したら上げて CHANGELOG.md に書く
