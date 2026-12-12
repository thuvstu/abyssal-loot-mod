"""自然生成の構造物 (バニラの世界に深淵の痕跡を置く)。

3 種類を structgen の Structure で組み、gen_data.py がまとめて書き出す。
- 深淵の祠 (abyss_shrine): 平原・森・タイガの地表。崩れた柱と祭壇、宝箱 1
- 深淵の見張り塔 (abyss_watchtower): 山・丘・荒野。はしごで登った頂上に宝箱、根元に樽
- 深淵の地下聖堂 (abyss_crypt): 地下 (y -40〜10)。スポナー 2 基に守られた宝箱 2

書き出すもの (すべて data/abyssalloot/ 以下)
- structure/<id>.nbt            ブロック配置 (宝箱・樽は LootTable、スポナーは SpawnData を持つ)
- worldgen/structure/<id>.json   ジグソー構造物 (1 部品)
- worldgen/template_pool/<id>/start.json
- worldgen/structure_set/<id>.json   出現間隔 (random_spread)
- worldgen/processor_list/weathered.json  石材の一部をひび割れ・苔むしに置き換える
- tags/worldgen/biome/has_structure/<id>.json
- loot_table/chests/<id>*.json
"""
from __future__ import annotations

from .structgen import AIR, Structure, block

NS = "abyssalloot:"


def B(spec: str):
    return block(spec)


# ---------------------------------------------------------------- 構造物

def shrine() -> Structure:
    """11x8x11。土台 2 段 + 床、四隅の崩れた柱、中央の祭壇と宝箱。"""
    s = Structure(11, 8, 11)
    s.box((1, 0, 1), (9, 1, 9), B("cobbled_deepslate"))
    s.box((0, 2, 0), (10, 2, 10), B("polished_blackstone_bricks"))
    s.box((2, 2, 2), (8, 2, 8), B("deepslate_tiles"))
    s.box((4, 2, 4), (6, 2, 6), B("chiseled_polished_blackstone"))
    s.box((0, 3, 0), (10, 7, 10), B(AIR))
    # 四隅の柱 (高さを変えて崩れた感じに)
    for (x, z), h in zip(((1, 1), (9, 1), (1, 9), (9, 9)), (4, 2, 3, 1)):
        s.box((x, 3, z), (x, 2 + h, z), B("polished_blackstone_bricks"))
        s.set(x, 3 + h, z, B("soul_lantern[hanging=false]") if h >= 3 else B("polished_blackstone_brick_slab[type=bottom]"))
    # 柱の間に崩れた壁
    for x in (3, 4, 6, 7):
        s.set(x, 3, 1, B("polished_blackstone_brick_wall"))
    for z in (3, 7):
        s.set(9, 3, z, B("polished_blackstone_brick_wall"))
    s.set(1, 3, 5, B("crying_obsidian"))
    s.set(1, 4, 5, B("crying_obsidian"))
    # 祭壇: 宝箱を挟んで紫水晶と魂の篝火
    s.set(5, 3, 5, B("chest[facing=south]"), {"id": "minecraft:chest", "LootTable": NS + "chests/abyss_shrine"})
    s.set(4, 3, 5, B("amethyst_cluster[facing=up]"))
    s.set(6, 3, 5, B("amethyst_cluster[facing=up]"))
    s.set(5, 3, 7, B("soul_campfire[lit=true,facing=south]"))
    s.set(5, 3, 3, B("polished_blackstone_stairs[facing=north]"))
    return s


def watchtower() -> Structure:
    """7x18x7。石レンガの塔、北の内壁にはしご、頂上に柵と屋根と宝箱、根元に樽。"""
    s = Structure(7, 18, 7)
    s.box((0, 0, 0), (6, 0, 6), B("stone_bricks"))
    s.box((0, 1, 0), (6, 11, 6), B("stone_bricks"), walls=True)
    s.box((1, 1, 1), (5, 11, 5), B(AIR))
    # 入口 (南) と窓
    s.box((3, 1, 6), (3, 2, 6), B(AIR))
    for y in (5, 9):
        s.set(0, y, 3, B("iron_bars"))
        s.set(6, y, 3, B("iron_bars"))
    # 柱 (四隅は苔石レンガで縦の線を出す)
    for x, z in ((0, 0), (6, 0), (0, 6), (6, 6)):
        s.box((x, 0, z), (x, 15, z), B("mossy_stone_bricks"))
    # 頂上の床とはしごの穴
    s.box((0, 12, 0), (6, 12, 6), B("spruce_planks"))
    for y in range(1, 13):
        s.set(3, y, 1, B("ladder[facing=south]"))
    s.box((0, 13, 0), (6, 15, 6), B(AIR))
    for x, z in ((0, 0), (6, 0), (0, 6), (6, 6)):
        s.box((x, 13, z), (x, 15, z), B("mossy_stone_bricks"))
    for i in range(1, 6):
        for x, z in ((i, 0), (i, 6), (0, i), (6, i)):
            s.set(x, 13, z, B("spruce_fence"))
    s.box((0, 16, 0), (6, 16, 6), B("spruce_slab[type=bottom]"))
    s.set(3, 16, 3, B("spruce_planks"))
    s.set(3, 17, 3, B("lightning_rod[facing=up]"))
    s.set(3, 15, 3, B("soul_lantern[hanging=true]"))
    s.set(3, 13, 4, B("chest[facing=north]"), {"id": "minecraft:chest", "LootTable": NS + "chests/abyss_watchtower"})
    s.set(5, 13, 5, B("crying_obsidian"))
    # 根元: 樽 (旅の物資) と灯り
    s.set(1, 1, 5, B("barrel[facing=up]"), {"id": "minecraft:barrel", "LootTable": NS + "chests/abyss_watchtower_supply"})
    s.set(5, 1, 5, B("soul_lantern[hanging=false]"))
    return s


def crypt() -> Structure:
    """17x8x17 の地下聖堂。十字の回廊、中央の祭壇、東西のスポナー、南北の宝箱。"""
    s = Structure(17, 8, 17)
    s.box((0, 0, 0), (16, 7, 16), B("deepslate_bricks"), hollow=True)
    s.box((1, 1, 1), (15, 6, 15), B("deepslate_bricks"))
    # 中央の広間と十字の回廊
    s.box((5, 1, 5), (11, 5, 11), B(AIR))
    s.box((1, 1, 7), (15, 4, 9), B(AIR))
    s.box((7, 1, 1), (9, 4, 15), B(AIR))
    s.box((1, 0, 1), (15, 0, 15), B("polished_deepslate"))
    s.box((6, 0, 6), (10, 0, 10), B("deepslate_tiles"))
    # 広間の柱と天井の灯り
    for x, z in ((5, 5), (11, 5), (5, 11), (11, 11)):
        s.box((x, 1, z), (x, 5, z), B("polished_deepslate_wall"))
    for x, z in ((6, 6), (10, 6), (6, 10), (10, 10)):
        s.set(x, 5, z, B("soul_lantern[hanging=true]"))
    # 祭壇
    s.set(8, 0, 8, B("soul_soil"))
    s.set(8, 1, 8, B("soul_campfire[lit=true,facing=north]"))
    s.set(7, 1, 8, B("chiseled_deepslate"))
    s.set(9, 1, 8, B("chiseled_deepslate"))
    # 東西の突き当たり: スポナー (鉄格子の檻の中)
    for x, mob, bars in ((2, "minecraft:skeleton", 3), (14, "minecraft:zombie", 13)):
        s.set(x, 1, 8, B("spawner"), {"id": "minecraft:mob_spawner", "SpawnData": {"entity": {"id": mob}}})
        for z in (7, 9):
            s.set(x, 1, z, B("cracked_deepslate_bricks"))
        s.set(bars, 2, 8, B("iron_bars"))
    # 南北の突き当たり: 宝箱
    s.set(8, 1, 2, B("chest[facing=south]"), {"id": "minecraft:chest", "LootTable": NS + "chests/abyss_crypt"})
    s.set(8, 1, 14, B("chest[facing=north]"), {"id": "minecraft:chest", "LootTable": NS + "chests/abyss_crypt"})
    for z in (1, 15):
        s.set(7, 1, z, B("candle[candles=3,lit=true]"))
        s.set(9, 1, z, B("candle[candles=2,lit=true]"))
    # 蜘蛛の巣 (回廊の角)
    for x, y, z in ((1, 4, 7), (15, 4, 9), (7, 4, 1), (9, 4, 15), (5, 5, 6), (11, 5, 10)):
        s.set(x, y, z, B("cobweb"))
    return s


# ---------------------------------------------------------------- 出現の設定

# id: (組み立て関数, バイオーム, 間隔, 最小間隔, salt, 地下か, 地形への馴染ませ方)
STRUCTURES = {
    "abyss_shrine": (shrine, ["minecraft:plains", "minecraft:sunflower_plains", "minecraft:meadow",
                              "#minecraft:is_forest", "#minecraft:is_taiga"], 34, 12, 731904417, False, "beard_thin"),
    "abyss_watchtower": (watchtower, ["#minecraft:is_mountain", "#minecraft:is_hill", "#minecraft:is_badlands",
                                      "minecraft:windswept_savanna"], 40, 14, 581230047, False, "beard_thin"),
    "abyss_crypt": (crypt, ["#minecraft:is_overworld"], 30, 10, 912744031, True, "encapsulate"),
}


def _count(lo: int, hi: int) -> list[dict]:
    if lo == hi == 1:
        return []
    return [{"function": "minecraft:set_count", "count": {"type": "minecraft:uniform", "min": lo, "max": hi}}]


def _pool(rolls: tuple[int, int], entries: list[tuple[str, int, int, int]]) -> dict:
    return {
        "rolls": {"type": "minecraft:uniform", "min": rolls[0], "max": rolls[1]},
        "entries": [{"type": "minecraft:item", "name": name, "weight": weight, **({"functions": f} if (f := _count(lo, hi)) else {})}
                    for name, weight, lo, hi in entries],
    }


def loot_tables(art_shards: list[str]) -> dict[str, dict]:
    """宝箱の中身。深淵の素材・消耗品と、バニラの生活物資を半々に混ぜる。"""
    M = lambda i: NS + i  # noqa: E731
    shrine_t = [
        _pool((1, 2), [(M("soul_shard"), 10, 1, 3), (M("abyss_heal_s"), 6, 1, 2), (M("abyss_heal_m"), 2, 1, 1),
                       (M("abyss_reveal"), 2, 1, 1)]),
        _pool((2, 3), [(M("abyss_teardrop"), 4, 1, 2), (M("abyss_ash_powder"), 5, 1, 3), (M("abyss_bone_charm"), 5, 1, 3),
                       (M("abyss_mist_wisp"), 3, 1, 2), (M("abyss_ember"), 3, 1, 2), (M("abyss_gold_vein"), 2, 1, 1)]),
        _pool((2, 4), [("minecraft:bread", 6, 1, 4), ("minecraft:amethyst_shard", 5, 2, 6), ("minecraft:candle", 4, 1, 3),
                       ("minecraft:iron_ingot", 4, 1, 3), ("minecraft:emerald", 2, 1, 2), ("minecraft:experience_bottle", 2, 1, 3)]),
    ]
    tower_t = [
        _pool((1, 2), [(M("soul_shard"), 8, 2, 4), (M("abyss_tele_s"), 3, 1, 1), (M("abyss_heal_m"), 4, 1, 1)]),
        _pool((2, 3), [(M("abyss_iron_rose"), 4, 1, 2), (M("abyss_thunder_thread"), 2, 1, 1), (M("abyss_night_pearl"), 2, 1, 1),
                       (M("abyss_frost_prism"), 3, 1, 2), (M("abyss_gold_vein"), 3, 1, 2), (M("abyss_star_seed"), 1, 1, 1)]),
        _pool((1, 3), [("minecraft:arrow", 6, 4, 12), ("minecraft:spyglass", 2, 1, 1), ("minecraft:map", 3, 1, 1),
                       ("minecraft:gold_ingot", 4, 1, 3), ("minecraft:diamond", 1, 1, 1), ("minecraft:name_tag", 1, 1, 1)]),
    ]
    supply_t = [
        _pool((3, 5), [("minecraft:bread", 6, 2, 5), ("minecraft:cooked_cod", 4, 1, 4), ("minecraft:torch", 5, 4, 12),
                       ("minecraft:coal", 4, 2, 6), ("minecraft:string", 3, 1, 4), ("minecraft:leather", 3, 1, 3),
                       ("minecraft:spruce_log", 3, 2, 6), (M("abyss_bone_charm"), 2, 1, 2)]),
    ]
    crypt_t = [
        _pool((2, 3), [(M("soul_shard"), 8, 2, 5), (M("soul_shard_pouch"), 1, 1, 1), (M("abyss_heal_m"), 4, 1, 2),
                       (M("abyss_reveal"), 3, 1, 1), (M("ancient_stone"), 3, 1, 1)]),
        # 武器の断片 (古代石・欠片と合わせると深淵の武器になる)
        _pool((0, 1), [(M(f"art_shard_{sid}"), 1, 1, 1) for sid in art_shards]),
        _pool((2, 3), [(M("abyss_lava_pearl"), 3, 1, 1), (M("abyss_night_pearl"), 3, 1, 1), (M("abyss_bloodroot"), 4, 1, 2),
                       (M("abyss_venom_sac"), 4, 1, 2), (M("abyss_moonstone"), 2, 1, 1), (M("abyss_void_splinter"), 1, 1, 1)]),
        _pool((2, 4), [("minecraft:bone", 6, 2, 6), ("minecraft:gold_ingot", 4, 1, 4), ("minecraft:diamond", 2, 1, 2),
                       ("minecraft:echo_shard", 1, 1, 1), ("minecraft:enchanted_book", 1, 1, 1), ("minecraft:golden_apple", 2, 1, 1),
                       ("minecraft:experience_bottle", 3, 2, 5)]),
    ]
    # 本は何かしらエンチャントを付ける
    for e in crypt_t[3]["entries"]:
        if e["name"] == "minecraft:enchanted_book":
            e["name"] = "minecraft:book"
            e["functions"] = [{"function": "minecraft:enchant_randomly"}]
    out = {}
    for name, pools in (("abyss_shrine", shrine_t), ("abyss_watchtower", tower_t),
                        ("abyss_watchtower_supply", supply_t), ("abyss_crypt", crypt_t)):
        out[name] = {"type": "minecraft:chest", "pools": pools, "random_sequence": f"{NS}chests/{name}"}
    return out


WEATHERED = {"processors": [{"processor_type": "minecraft:rule", "rules": [
    {"input_predicate": {"predicate_type": "minecraft:random_block_match", "block": f"minecraft:{src}", "probability": p},
     "location_predicate": {"predicate_type": "minecraft:always_true"},
     "output_state": {"Name": f"minecraft:{dst}"}}
    for src, dst, p in (("stone_bricks", "cracked_stone_bricks", 0.2), ("stone_bricks", "mossy_stone_bricks", 0.15),
                        ("polished_blackstone_bricks", "cracked_polished_blackstone_bricks", 0.25),
                        ("deepslate_bricks", "cracked_deepslate_bricks", 0.2), ("deepslate_tiles", "cracked_deepslate_tiles", 0.15))]}]}


def worldgen_files() -> dict[str, dict]:
    """data/abyssalloot/ からの相対パス -> JSON。"""
    out: dict[str, dict] = {"worldgen/processor_list/weathered.json": WEATHERED}
    for sid, (_build, biomes, spacing, sep, salt, underground, adapt) in STRUCTURES.items():
        doc = {
            "type": "minecraft:jigsaw",
            "biomes": f"#{NS}has_structure/{sid}",
            "step": "underground_structures" if underground else "surface_structures",
            "spawn_overrides": {},
            "terrain_adaptation": adapt,
            "start_pool": f"{NS}{sid}/start",
            "size": 1,
            "max_distance_from_center": 80,
            "use_expansion_hack": False,
        }
        if underground:
            doc["start_height"] = {"type": "minecraft:uniform", "min_inclusive": {"absolute": -40},
                                   "max_inclusive": {"absolute": 10}}
        else:
            doc["start_height"] = {"absolute": -2 if sid == "abyss_shrine" else -1}
            doc["project_start_to_heightmap"] = "WORLD_SURFACE_WG"
        out[f"worldgen/structure/{sid}.json"] = doc
        out[f"worldgen/template_pool/{sid}/start.json"] = {
            "fallback": "minecraft:empty",
            "elements": [{"weight": 1, "element": {"element_type": "minecraft:single_pool_element",
                                                   "location": NS + sid, "projection": "rigid",
                                                   "processors": f"{NS}weathered"}}],
        }
        out[f"worldgen/structure_set/{sid}.json"] = {
            "structures": [{"structure": NS + sid, "weight": 1}],
            "placement": {"type": "minecraft:random_spread", "spacing": spacing, "separation": sep, "salt": salt},
        }
        out[f"tags/worldgen/biome/has_structure/{sid}.json"] = {"replace": False, "values": biomes}
    return out
