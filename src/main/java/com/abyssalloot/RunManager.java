package com.abyssalloot;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 層進行・ウェーブ・ボス・職業適用.
 * 原作: FINAL_FLOOR=25, 5層ごとボス, TRUE_FLOOR=26, PINNACLE_FLOOR=27.
 * 同ワールドにアリーナを展開する方式 (Dimensionは後続で追加).
 */
public final class RunManager {
    private RunManager() {}

    /** 層主ボス -> ボスバー */
    public static final Map<Monster, ServerBossEvent> BOSS_BARS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * チャンクごとアンロードされたボスのバー (UUID -> バー)。
     * 再ロードで別インスタンスになるので、EntityJoinLevelEvent で BOSS_BARS へ付け替える。
     */
    static final Map<UUID, ServerBossEvent> PARKED_BOSS_BARS = new ConcurrentHashMap<>();

    /** 悪夢化: 無限深淵のこの層以降のエリートが悪夢になる (精鋭の先の段階) */
    public static final int NIGHTMARE_MIN_FLOOR = 30;
    /** 悪夢化の確率 (エリートのうち 50%) */
    public static final double NIGHTMARE_CHANCE = 0.50;

    /** アリーナ半径・塀高は {@link ArenaManager} に移動 */

    /** 原作 DIFFICULTIES のHP倍率 (normal/hard/hell/inferno/omega) */
    public static double diffHpMult(ServerPlayer player) {
        return GameData.difficultyById(player.getData(ModAttachments.DIFF.get())).hpMul();
    }

    /** 原作 DIFFICULTIES の攻撃倍率 */
    public static double diffDmgMult(ServerPlayer player) {
        return GameData.difficultyById(player.getData(ModAttachments.DIFF.get())).dmgMul();
    }

    /** 原作 DIFFICULTIES の魂倍率 */
    public static double diffSoulMult(ServerPlayer player) {
        return GameData.difficultyById(player.getData(ModAttachments.DIFF.get())).soulMul();
    }

    public static boolean isBossrush(ServerPlayer player) {
        return "bossrush".equals(player.getData(ModAttachments.MODE.get()));
    }

    public static boolean isCovenant(ServerPlayer player) {
        return "covenant".equals(player.getData(ModAttachments.MODE.get()));
    }

    public static boolean isDaily(ServerPlayer player) {
        return "daily".equals(player.getData(ModAttachments.MODE.get()));
    }

    /** 日替わりプリセット (原作 getDailyRun と同じくUTC日で7種ローテ) */
    public static String dailyPreset() {
        long day = LocalDate.now(ZoneOffset.UTC).toEpochDay();
        return GameData.dailyModForDay(day).id();
    }

    /** 現在の日替わり効果 (dailyモードでない時は null) */
    public static GameData.DailyMod dailyMod(ServerPlayer player) {
        if (!isDaily(player)) return null;
        return dailyMod();
    }

    /** 今日の日替わり効果 (モード不問) */
    public static GameData.DailyMod dailyMod() {
        long day = LocalDate.now(ZoneOffset.UTC).toEpochDay();
        return GameData.dailyModForDay(day);
    }

    private static List<String> csvList(String raw) {
        if (raw == null || raw.isBlank()) return new ArrayList<>();
        return new ArrayList<>(Arrays.asList(raw.split(",")));
    }

    public static Set<String> sigilsOf(ServerPlayer player) {
        return new HashSet<>(csvList(player.getData(ModAttachments.SIGILS.get())));
    }

    public static void setSigils(ServerPlayer player, Set<String> sigils) {
        player.setData(ModAttachments.SIGILS.get(), String.join(",", sigils));
    }

    /* ---------------- 回復・ゲージ・報酬 (呪印の効果を一箇所で適用) ---------------- */

    /**
     * 戦闘回復・回復アイテム・休息・層移動の回復. 飢餓の呪印で回復量×0.58 (原作 healPlayer).
     * 初期HP・蘇生HPは対象外なので、この関数を通さない.
     */
    public static void heal(ServerPlayer player, double amount) {
        if (amount <= 0 || !player.isAlive()) return;
        double rate = GameData.trialRules(sigilsOf(player)).healing();
        player.heal((float) (amount * rate));
    }

    /**
     * 奥義ゲージの獲得 (原作 gainEnergy / weaponArtGauge). 鈍痛の呪印で×0.70.
     * 魂の報酬倍率(呪印・難易度など)は関係しない.
     */
    public static void addGauge(ServerPlayer player, double raw) {
        if (raw <= 0 || !player.isAlive()) return;
        double rate = GameData.trialRules(sigilsOf(player)).energy()
                * (1 + boonLv(player, "energy") * 0.35)
                * (1 + StatCalc.wbonusOf(player).energyPct() / 100.0)
                * (1 + StatCalc.affixPlusExtra(player, "energyPct") / 100.0);
        // 呪い (xpPct): 成長阻害でゲージ増加が鈍る (呪喰らいで無効化)
        var held = player.getMainHandItem();
        if (GearData.curseActive(player, held) && "xpPct".equals(GearData.curseOf(held))) {
            rate *= 1 + GearData.curseValueOf(held) / 100.0;
        }
        // fate「時の歪み」: 魂ゲージ2倍 (原作の経験値2倍に対応)
        if (hasFate(player, "timewarp")) rate *= 2;
        // 弾幕の獄: ゲージ増加1.5倍 (被弾軽減と引き換えの乱戦モード)
        if ("danmaku".equals(player.getData(ModAttachments.MODE.get()))) rate *= 1.5;
        float cur = player.getData(ModAttachments.SOUL.get());
        float next = (float) Math.min(100.0, cur + raw * rate);
        player.setData(ModAttachments.SOUL.get(), next);
        if (cur < 100f && next >= 100f) {
            player.displayClientMessage(KeyText.line("§d◆ 魂ゲージMAX！", "art", "§d で武器奥義！"), true);
            // 恩寵「絶対領域」: ゲージ100%で3秒の無敵バリア
            if (boonLv(player, "absolute_domain") > 0) {
                player.setData(ModAttachments.IFRAME.get(), 3.0f);
                player.displayClientMessage(Component.literal("§b◆ 絶対領域展開！"), false);
            }
        }
        // ゲージの変動をHUDに即時反映 (0.2秒に1回に間引き)
        CombatHandler.sendHudSoon(player);
    }

    /** 魂の報酬倍率 (原作 calculateRunReward: モード×難易度×呪印×日替わり×異変) */
    public static double rewardMult(ServerPlayer player) {
        double m = GameData.soulMult(sigilsOf(player)) * diffSoulMult(player)
                * GameData.modeSoulMult(player.getData(ModAttachments.MODE.get()));
        if (isDaily(player)) {
            var dm = dailyMod();
            if (dm != null) m *= dm.soul();
        }
        var mut = currentMutation(player);
        if (mut != null) m *= mut.gold();
        return m;
    }

    /** 素材個数: 報酬倍率と幸運(+4%/点)を掛け、端数は確率丸め (1個でも無駄にならない) */
    public static int materialCount(ServerPlayer player, double base) {
        int fortune = (int) StatCalc.attrEff(player, 4);
        var rand = player.getRandom();
        double amount = base * rewardMult(player);
        // 遺物「盗賊の金貨」: 素材2倍 / 技能「強欲の契」: +60% / 恩寵「強欲の刻印」: +55%/Lv
        if (relicFlagsOf(player).contains("coin")) amount *= 2;
        if (passivesOf(player).contains("greedy")) amount *= 1.6;
        if (boonLv(player, "greed") > 0) amount *= 1 + 0.55 * boonLv(player, "greed");
        // fate「呪いの霧」: 戦利品2倍
        if (hasFate(player, "mist")) amount *= 2;
        // 祭壇「黄金」: 素材+150%
        if ("gold".equals(activeShrine(player))) amount *= 2.5;
        return GameData.materialAmount(amount, fortune, rand::nextDouble);
    }

    /** 素材アイテムの所持数 (古代石・混沌・虚空) */
    public static int countMats(ServerPlayer player, Item item) {
        int n = 0;
        var inv = player.getInventory();
        for (var s : inv.getNonEquipmentItems()) {
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    /** 素材をn個消費 (不足ならfalse) */
    public static boolean takeMats(ServerPlayer player, Item item, int n) {
        if (countMats(player, item) < n) return false;
        var inv = player.getInventory();
        int left = n;
        for (var s : inv.getNonEquipmentItems()) {
            if (left <= 0) break;
            if (s.is(item)) {
                int take = Math.min(left, s.getCount());
                s.shrink(take);
                left -= take;
            }
        }
        return true;
    }

    /** 祝福CSVの解析結果キャッシュ (毎tickの boonLv 呼び出しでMapを作り直さない) */
    private record CachedBoons(String raw, Map<String, Integer> values) {}

    private static final Map<UUID, CachedBoons> BOON_CACHE = new ConcurrentHashMap<>();

    /** ウェーブ実体の不足が連続した秒数 (一時的なチャンク外れで早期開放しないため) */
    private static final Map<UUID, Integer> MISSING_CHECKS = new ConcurrentHashMap<>();

    public static Map<String, Integer> boonsOf(ServerPlayer player) {
        String raw = player.getData(ModAttachments.BOONS.get());
        String key = raw == null ? "" : raw;
        CachedBoons cached = BOON_CACHE.get(player.getUUID());
        if (cached != null && cached.raw().equals(key)) return cached.values();
        var map = new HashMap<String, Integer>();
        if (!key.isBlank()) {
            for (String e : key.split(",")) {
                String[] kv = e.split(":");
                if (kv.length == 2) {
                    try {
                        map.put(kv[0], map.getOrDefault(kv[0], 0) + Math.max(0, Integer.parseInt(kv[1])));
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        var values = Map.copyOf(map);
        BOON_CACHE.put(player.getUUID(), new CachedBoons(key, values));
        return values;
    }

    public static void addBoon(ServerPlayer player, String id) {
        var map = new HashMap<>(boonsOf(player));
        map.put(id, map.getOrDefault(id, 0) + 1);
        var sb = new StringBuilder();
        for (var e : map.entrySet()) {
            if (!sb.isEmpty()) sb.append(",");
            sb.append(e.getKey()).append(":").append(e.getValue());
        }
        player.setData(ModAttachments.BOONS.get(), sb.toString());
        BOON_CACHE.remove(player.getUUID());
        StatCalc.invalidateCaches(player);
    }

    public static int boonLv(ServerPlayer player, String id) {
        return boonsOf(player).getOrDefault(id, 0);
    }

    /** 未選択の祝福選択の残数 (原作 engine.ts pendingBoons) */
    public static int pendingBoonsOf(ServerPlayer player) {
        return Math.max(0, player.getData(ModAttachments.PENDING_BOONS.get()));
    }

    /** 未選択の祝福選択を n 回追加 (レベルアップなど)。盟約モードでは無効 */
    public static void addPendingBoons(ServerPlayer player, int n) {
        if (n <= 0 || isCovenant(player)) return;
        player.setData(ModAttachments.PENDING_BOONS.get(), pendingBoonsOf(player) + n);
    }

    public static void setPendingBoons(ServerPlayer player, int n) {
        player.setData(ModAttachments.PENDING_BOONS.get(), Math.max(0, n));
    }

    public static boolean isRunLocked(ServerPlayer player) {
        return player.getData(ModAttachments.RUN_LOCK.get()) != 0;
    }

    /* ---------------- 遺物・技能・fate ---------------- */

    public static List<String> relicsOf(ServerPlayer player) {
        return csvList(player.getData(ModAttachments.RELICS.get()));
    }

    public static Set<String> relicFlagsOf(ServerPlayer player) {
        return GameData.relicFlags(relicsOf(player));
    }

    /** 遺物の取得 (原作: ラン中最大2つ) */
    public static boolean addRelic(ServerPlayer player, String id) {
        var owned = relicsOf(player);
        if (owned.contains(id) || owned.size() >= 2) return false;
        if (GameData.relicById(id) == null) return false;
        owned.add(id);
        player.setData(ModAttachments.RELICS.get(), String.join(",", owned));
        StatCalc.invalidateCaches(player);
        return true;
    }

    public static List<String> passivesOf(ServerPlayer player) {
        return csvList(player.getData(ModAttachments.PASSIVES.get()));
    }

    public static Set<String> passiveFlagsOf(ServerPlayer player) {
        return GameData.passiveFlags(passivesOf(player));
    }

    public static boolean addPassive(ServerPlayer player, String id) {
        var owned = passivesOf(player);
        if (owned.contains(id)) return false;
        if (GameData.passiveById(id) == null) return false;
        owned.add(id);
        player.setData(ModAttachments.PASSIVES.get(), String.join(",", owned));
        // ステータス系は即時反映
        GameData.HeroClass cls = GameData.HeroClass.byId(player.getData(ModAttachments.HERO_CLASS.get()));
        StatCalc.applyClass(player, cls, player.getData(ModAttachments.LEVEL.get()));
        return true;
    }

    /** fate効果の有無 (呪いの霧 mist / 時の歪み timewarp) */
    public static boolean hasFate(ServerPlayer player, String fate) {
        long now = player.level().getGameTime();
        return switch (fate) {
            case "mist" -> now < player.getData(ModAttachments.FATE_MIST.get());
            case "timewarp" -> now < player.getData(ModAttachments.FATE_TIME.get());
            default -> false;
        };
    }

    public static void setFate(ServerPlayer player, String fate, int ticks) {
        long until = player.level().getGameTime() + ticks;
        if ("mist".equals(fate)) player.setData(ModAttachments.FATE_MIST.get(), until);
        else if ("timewarp".equals(fate)) player.setData(ModAttachments.FATE_TIME.get(), until);
    }

    /**
     * 運命の祭壇の効果 (原作 shrine_fate の5種)。
     * rage=与ダメ+60%・被ダメ+20% / gold=素材+150%・最大HP-20 / haste=攻速+40%・移動+30% /
     * armor=被ダメ-50%・回避不可 / scourge=毎秒2損耗・運+100。
     */
    public static void setShrine(ServerPlayer player, String fate, int ticks) {
        player.setData(ModAttachments.SHRINE_FATE.get(), fate);
        player.setData(ModAttachments.SHRINE_UNTIL.get(), player.level().getGameTime() + ticks);
        if ("haste".equals(fate)) {
            // 移動+30% ≒ SPEED II。攻速+40%は属性に直接載せ、終了時に戻す
            player.addEffect(new MobEffectInstance(MobEffects.SPEED, ticks, 1, false, false));
            syncShrineHaste(player);
        }
        if ("armor".equals(fate)) {
            // 回避不可: CTを満たす
            player.setData(ModAttachments.DASH_CD.get(),
                    Math.max(player.getData(ModAttachments.DASH_CD.get()), ticks / 20f));
        }
    }

    private static final net.minecraft.resources.Identifier SHRINE_HASTE_ID =
            net.minecraft.resources.Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "shrine_haste");

    /**
     * 祭壇「haste」の攻速+40% を、効果中だけ一時修飾子として付ける (毎秒呼ぶ)。
     * 基礎値を書き換えないので、死亡・ログアウト・サーバー停止をまたいでも倍率が残らず、重ね掛けもされない。
     */
    static void syncShrineHaste(ServerPlayer player) {
        var atkSpd = player.getAttribute(Attributes.ATTACK_SPEED);
        if (atkSpd == null) return;
        boolean want = "haste".equals(activeShrine(player));
        boolean has = atkSpd.hasModifier(SHRINE_HASTE_ID);
        if (want && !has) {
            atkSpd.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    SHRINE_HASTE_ID, 0.4,
                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        } else if (!want && has) {
            atkSpd.removeModifier(SHRINE_HASTE_ID);
        }
    }

    /** 有効な祭壇効果ID (なければ null) */
    public static String activeShrine(ServerPlayer player) {
        String f = player.getData(ModAttachments.SHRINE_FATE.get());
        if (f == null || f.isBlank()) return null;
        return player.level().getGameTime() < player.getData(ModAttachments.SHRINE_UNTIL.get()) ? f : null;
    }

    /** 出撃: 現在地の近くに試練アリーナを整地し第1ウェーブを出す */
    public static void startRun(ServerPlayer player) {
        String why = ArenaGuard.whyNotHere(player);
        if (why != null) {  // 出撃できない場所 (水中・他人のアリーナの近く・高さの端)
            player.sendSystemMessage(Component.literal("§c" + why));
            return;
        }
        DefeatLog.reset(player);
        // 開いていたGUI (商店・鍛造など) を閉じてから出撃する
        player.closeContainer();
        clearRunField(player);
        int floor = 1;
        String mode = player.getData(ModAttachments.MODE.get());
        resetRunState(player, floor);
        if ("omega".equals(mode)) grantOmegaSigils(player);
        // 出撃中は呪印・モード・難易度を固定 (原作 /api/expeditions の条件固定に対応)
        player.setData(ModAttachments.RUN_LOCK.get(), 1);
        GameData.HeroClass cls = GameData.HeroClass.byId(player.getData(ModAttachments.HERO_CLASS.get()));
        // 前回の bossrush が異常終了していても、まず本来レベルへ戻す
        restoreBaseLevel(player);
        int level = player.getData(ModAttachments.LEVEL.get());
        if ("bossrush".equals(mode)) {
            // bossrush の Lv10 は一時的なもの。終了時に元へ戻すため保存する
            player.setData(ModAttachments.BASE_LEVEL.get(), level);
            level = 10;
        }
        grantHeirloom(player);
        StatCalc.applyClass(player, cls, level);
        ArenaManager.buildArena(player);
        spawnWave(player, floor);
        double soul = rewardMult(player);
        player.displayClientMessage(Component.literal(
                "§5深淵潜行開始 — 第1層 [" + mode + "/" + player.getData(ModAttachments.DIFF.get())
                        + "] 魂倍率×" + String.format("%.2f", soul)), false);
        showFirstRunTutorial(player);
    }

    /** 終焉の契約モード: 全8呪印を強制付与 (原作 omega) */
    private static void grantOmegaSigils(ServerPlayer player) {
        var all = new HashSet<String>();
        for (GameData.Sigil s : GameData.Sigil.values()) all.add(s.id);
        setSigils(player, all);
        player.sendSystemMessage(Component.literal("§d終焉の契約: 全8呪印を強制付与"));
    }

    /** bossrush 開始前のレベルが保存されていれば復元する */
    private static void restoreBaseLevel(ServerPlayer player) {
        int base = player.getData(ModAttachments.BASE_LEVEL.get());
        if (base > 0) {
            player.setData(ModAttachments.LEVEL.get(), base);
            player.setData(ModAttachments.BASE_LEVEL.get(), 0);
        }
    }

    /** 継承装備があれば受け取る (インベントリ満杯時は足元に落とす) */
    private static void grantHeirloom(ServerPlayer player) {
        var heirloom = player.getData(ModAttachments.HEIRLOOM.get());
        if (heirloom == null || heirloom.isEmpty()) return;
        // インベントリ満杯時は足元に落とす (継承装備を消失させない)
        LootHandler.giveOrDrop(player, heirloom.copy());
        player.sendSystemMessage(Component.literal("§6血脈の装備を受け継いだ: " + heirloom.getHoverName().getString()));
        player.setData(ModAttachments.HEIRLOOM.get(), ItemStack.EMPTY.copy());
    }

    /** 初出撃チュートリアル (2回目以降は出さない。/abyss help で再読可) */
    private static void showFirstRunTutorial(ServerPlayer player) {
        if (player.getData(ModAttachments.TUTOR.get()) != 0) return;
        player.setData(ModAttachments.TUTOR.get(), 1);
        player.sendSystemMessage(Component.literal("§6━━━ 初潜行ガイド ━━━"));
        player.sendSystemMessage(Component.literal("§f1. 左クリックで攻撃。敵を倒して魂ゲージを溜めよう"));
        player.sendSystemMessage(KeyText.line("§f2. ゲージMAXで §b", "art", "§f (武器奥義) が撃てる。")
                .append(KeyText.key("skill")).append(Component.literal("§f は職業の必殺技、"))
                .append(KeyText.key("sub")).append(Component.literal("§f は小技")));
        player.sendSystemMessage(KeyText.line("§f3. §a", "dash", "§f は回避ダッシュ。敵の攻撃に合わせると「見切り」で魂+14"));
        player.sendSystemMessage(KeyText.line("§f4. 敵を全滅させると転移門が開く → 門をくぐって次層 (§b", "hub", "§f で操作ハブ)"));
        player.sendSystemMessage(Component.literal("§f5. レベルアップで祝福3択の画面が開く (選ぶまで保存)。属性1点・5層ごとに層主"));
        player.sendSystemMessage(KeyText.line("§f6. §e", "quick", "§f で回復・魂の消耗品を1個即使用 (HP・魂・浄化の順)"));
        player.sendSystemMessage(Component.literal("§7詳しくは /abyss help ／設定は /abyss menu"));
    }

    /**
     * 出撃の初期化: 全ラン依存状態を既定値に戻す (出撃開始時).
     * データ区分: ①ラン依存の提示・イベント (clearLingeringRunState で消える) /
     * ②ラン中の集計・スタック・CT (ここで消える) /
     * ③永続 (レベル・実績・HEIRLOOM・装備 — ここでは触らない).
     */
    private static void resetRunState(ServerPlayer player, int floor) {
        // ① 提示・イベント・層状態 (endRun/retire と共通のクリア処理)
        clearLingeringRunState(player);
        // ② 進行カウンタ・ラン中スタック・CT
        player.setData(ModAttachments.FLOOR.get(), floor);
        player.setData(ModAttachments.KILLS.get(), 0);
        player.setData(ModAttachments.FLOOR_KILLS.get(), 0);
        player.setData(ModAttachments.PORTAL_OPEN.get(), 0);
        player.setData(ModAttachments.WAVE_TOTAL.get(), 0);
        player.setData(ModAttachments.SOUL.get(), 0f);
        player.setData(ModAttachments.COMBO.get(), 0);
        player.setData(ModAttachments.BOSSES.get(), "");
        player.setData(ModAttachments.RELICS.get(), "");
        player.setData(ModAttachments.PASSIVES.get(), "");
        player.setData(ModAttachments.ART_USES.get(), 0);
        player.setData(ModAttachments.PERFECT.get(), 0);
        player.setData(ModAttachments.EVENT_TOTAL.get(), 0);
        player.setData(ModAttachments.MIRROR_USED.get(), 0);
        player.setData(ModAttachments.HARVEST.get(), 0);
        player.setData(ModAttachments.BEST_COMBO.get(), 0);
        player.setData(ModAttachments.DMG_DEALT.get(), 0);
        player.setData(ModAttachments.SCYTHE.get(), 0);
        player.setData(ModAttachments.GCNT.get(), 0);
        player.setData(ModAttachments.FOLLOW_HIT.get(), 0);
        player.setData(ModAttachments.SUB_CD.get(), 0f);
        player.setData(ModAttachments.SUB_SHIELD.get(), 0f);
        player.setData(ModAttachments.PARRY_TICK.get(), -1000L);
        player.setData(ModAttachments.LIGHT_CD.get(), 0f);
        player.setData(ModAttachments.SKILL_CD.get(), 0f);
        player.setData(ModAttachments.DASH_CD.get(), 0f);
        player.setData(ModAttachments.IFRAME.get(), 0f);
        player.setData(ModAttachments.COUNTER.get(), 0f);
        player.setData(ModAttachments.FORTIFY.get(), 0f);
    }

    /** 原作の魂の内訳をチャットに出す (勝利時の要約). 報酬の欠片とは別の換算値 */
    static void sendSoulSummary(ServerPlayer player, boolean trueCleared) {
        var sigils = sigilsOf(player);
        int score = calcScore(player, true);
        var r = GameData.runReward(player.getData(ModAttachments.FLOOR.get()),
                player.getData(ModAttachments.KILLS.get()),
                player.getData(ModAttachments.LEVEL.get()), score, true, trueCleared,
                1.0, diffSoulMult(player), GameData.soulMult(sigils));
        player.sendSystemMessage(Component.literal(String.format(
                "§d原作換算の魂: 基礎%d (スコア%d) → 難度・呪印込み%d (呪印ボーナス+%d)",
                r.baseSouls(), score, r.beforeTrials(), r.trialBonus())));
    }

    /** 原作 summarize の写し (FLOOR・日替わり・モード・難易度の倍率込み) */
    public static int calcScore(ServerPlayer player, boolean victory) {
        String mode = player.getData(ModAttachments.MODE.get());
        double dailyRate = 1.0;
        if (isDaily(player)) {
            var dm = dailyMod();
            if (dm != null) dailyRate = dm.score();
        }
        int base = GameData.baseScore(
                player.getData(ModAttachments.FLOOR.get()),
                player.getData(ModAttachments.KILLS.get()),
                player.getData(ModAttachments.LEVEL.get()),
                FloorEvents.countShards(player),
                player.getData(ModAttachments.DMG_DEALT.get()),
                victory,
                player.getData(ModAttachments.BEST_COMBO.get()),
                player.getData(ModAttachments.PERFECT.get()),
                "danmaku".equals(mode));
        return GameData.finalScore(base, dailyRate, mode, player.getData(ModAttachments.DIFF.get()));
    }

    public static void victory(ServerPlayer player) {
        announce(player, "§6§l深淵踏破", "§e虚無の底へ辿り着いた");
        if (isDaily(player)) {
            player.sendSystemMessage(Component.literal("§6★ 日替わり深淵【" + dailyPreset() + "】踏破！ ★"));
        } else {
            player.sendSystemMessage(Component.literal("§6★ 深淵踏破！虚無神を打ち果たした！ ★"));
        }
        player.sendSystemMessage(Component.literal("§e報酬: 魂の欠片×16 / Abyss武器 / 手持ち武器1点を /abyss keep で継承可能"));
        player.sendSystemMessage(Component.literal("§5真の深淵が開いた… /abyss true で《ニヒル・ゼロ》に挑め"));
        int shards = materialCount(player, 16);
        LootHandler.giveOrDrop(player, new ItemStack(ModItems.SOUL_SHARD.get(), shards));
        player.sendSystemMessage(Component.literal("§e魂の欠片 ×" + shards + " (呪印・難易度・幸運の倍率込み)"));
        var styles = GameData.WeaponStyle.DROPPABLE;
        LootHandler.giveOrDrop(player, GearFactory.makePrizeWeapon(styles[player.getRandom().nextInt(styles.length)],
                player.getRandom(), StatCalc.luckOf(player), 25));
        sendSoulSummary(player, false);
        Achievements.grantAch(player, "full-clear", "深淵を終わらせた者", 16);
        if (isCovenant(player)) {
            Achievements.grant(player, "covenant-kept");
        }
        // 潜行リザルト (endRunで層情報が消える前に出す)
        showRunSummary(player, true);
        // 出撃終了: 条件固定を解除
        endRun(player);
    }

    /**
     * リタイア: 出撃を中断し、アリーナのバリアを除去して残存MOBを消す。
     * 装備・欠片は保持される (原作の帰還に相当)。
     */
    public static void retire(ServerPlayer player) {
        retire(player, false);
    }

    /** defeated = 倒れて追い出された (結果を「敗北」として出し、ふり返りと再出撃ボタンを添える) */
    public static void retire(ServerPlayer player, boolean defeated) {
        // リザルトは撤退時の到達状況 (獲得内容は消去前に数えておく)
        boolean hadRun = player.getData(ModAttachments.RUN_LOCK.get()) != 0;
        int boonCount = boonsOf(player).size();
        int relicCount = relicsOf(player).size();
        int passiveCount = passivesOf(player).size();
        clearRunField(player);
        ArenaManager.clearArenaBarriers(player, true);  // 地形を戻して元の位置へ
        player.setData(ModAttachments.WAVE_TOTAL.get(), 0);
        player.setData(ModAttachments.FLOOR_KILLS.get(), 0);
        player.setData(ModAttachments.PORTAL_OPEN.get(), 0);
        player.setData(ModAttachments.RUN_LOCK.get(), 0);
        clearLingeringRunState(player);
        // 呪印・祝福・遺物の補正を外し、素のステータスへ戻す (最大HP/攻撃速度の残りを防ぐ)
        restoreBaseLevel(player);
        var clsR = GameData.HeroClass.byId(player.getData(ModAttachments.HERO_CLASS.get()));
        StatCalc.applyClass(player, clsR, player.getData(ModAttachments.LEVEL.get()), true);
        // 開いていたGUI (商店・鍛造・比較など) を強制的に閉じる
        player.closeContainer();
        CombatHandler.sendHud(player);
        if (!defeated) {
            player.sendSystemMessage(Component.literal("§7リタイアした (装備・欠片は保持)。再出撃は /abyss start"));
        }
        if (hadRun) {
            showRunSummary(player, false, defeated, boonCount, relicCount, passiveCount);
            if (defeated) DefeatLog.showDefeat(player);
        }
    }

    /** 戦場の掃除: 前回アリーナのバリア除去・残存MOB消去・ボスバー解除 (再出撃・死亡時に使用) */
    public static void clearRunField(ServerPlayer player) {
        // 開いている転移門・設置型スキルを撤去する (次の出撃で残らないように)
        TransferGate.close(player);
        SubSkills.clear(player);
        MISSING_CHECKS.remove(player.getUUID());
        ArenaManager.clearArenaBarriers(player);
        clearAbyssMobs(player);
        synchronized (BOSS_BARS) {
            for (var e : BOSS_BARS.entrySet()) {
                e.getValue().removePlayer(player);
            }
        }
    }

    /** アリーナ周辺の深淵MOB (wave・召喚物・ボス) をすべて消す. 層移動・終了時の取りこぼし防止 */
    public static void clearAbyssMobs(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) return;
        BlockPos center = ArenaManager.arenaCenterOf(player);
        AABB box = center != null
                ? new AABB(center).inflate(96)
                : player.getBoundingBox().inflate(96);
        UUID ownerId = player.getUUID();
        for (Mob m : level.getEntitiesOfClass(Mob.class, box, e -> {
            if (!e.isAlive() || e.isRemoved()) return false;
            if (!(LootHandler.hasAbyssTag(e) || BOSS_BARS.containsKey(e))) return false;
            // 他プレイヤーのウェーブを巻き込まない (旧データの所有者なしだけは掃除対象)
            UUID owner = Enemies.waveOwner(e);
            return owner == null || owner.equals(ownerId);
        })) {
            m.discard();
        }
        // 消したボスのバーが残らないようにする
        synchronized (BOSS_BARS) {
            BOSS_BARS.entrySet().removeIf(e -> e.getKey().isRemoved() || !e.getKey().isAlive());
        }
    }

    /** 真の深淵 (第26層) か */
    public static boolean isTrueFloor(ServerPlayer player) {
        return player.getData(ModAttachments.FLOOR.get()) == 26;
    }

    /**
     * 層の異変を抽選 (原作 rollFloorMutation). 異変が出なかった層では必ず解除する.
     * (旧版は解除しなかったため、前の層の異変が次の層まで残っていた)
     */
    public static String rollMutation(ServerPlayer player, int floor) {
        var m = GameData.rollMutation(player.getRandom()::nextDouble, floor);
        String id = m == null ? "" : m.id();
        player.setData(ModAttachments.MUTATION.get(), id);
        if (m != null) {
            player.sendSystemMessage(Component.literal("§d《異変 — " + m.name() + "》" + m.desc()));
        }
        return id;
    }

    /** 層のダンジョン特性を抽選 (65%で1つ)。異変とは別枠 */
    public static String rollDungeon(ServerPlayer player) {
        String id = "";
        if (player.getRandom().nextDouble() < 0.65) {
            var pool = GameData.DUNGEON_TRAITS;
            var t = pool.get(player.getRandom().nextInt(pool.size()));
            id = t.id();
            player.sendSystemMessage(Component.literal("§5《地相 — " + t.name() + "》" + t.desc()));
        }
        player.setData(ModAttachments.DUNGEON.get(), id);
        return id;
    }

    /** 現在層のダンジョン特性 (なければ null) */
    public static GameData.DungeonTrait currentDungeon(ServerPlayer player) {
        String id = player.getData(ModAttachments.DUNGEON.get());
        return id == null || id.isEmpty() ? null : GameData.dungeonById(id);
    }

    /** 現在層の異変 (なければ null) */
    public static GameData.Mutation currentMutation(ServerPlayer player) {
        String id = player.getData(ModAttachments.MUTATION.get());
        return id == null || id.isEmpty() ? null : GameData.mutationById(id);
    }

    public static String mutationName(String id) {
        var m = GameData.mutationById(id);
        return m == null ? "静穏" : m.name();
    }

    public static boolean hasMutation(ServerPlayer player, String id) {
        return id.equals(player.getData(ModAttachments.MUTATION.get()));
    }

    /**
     * 出撃の終了処理 (勝利・踏破)。条件固定を解除し、提示中の祝福/遺物/商店などの
     * ラン依存状態を必ず消す (次の出撃に前ランの未選択が引きずられないように)。
     */
    static void endRun(ServerPlayer player) {
        TransferGate.close(player);
        clearAbyssMobs(player);
        player.setData(ModAttachments.FLOOR.get(), 1);
        player.setData(ModAttachments.FLOOR_KILLS.get(), 0);
        player.setData(ModAttachments.PORTAL_OPEN.get(), 0);
        player.setData(ModAttachments.RUN_LOCK.get(), 0);
        player.setData(ModAttachments.WAVE_TOTAL.get(), 0);
        clearLingeringRunState(player);
        // bossrush の Lv10 ステータスなど、ラン中の適用を本来レベルに戻す
        restoreBaseLevel(player);
        var clsE = GameData.HeroClass.byId(player.getData(ModAttachments.HERO_CLASS.get()));
        StatCalc.applyClass(player, clsE, player.getData(ModAttachments.LEVEL.get()), true);
        player.level().playSound(null, player.blockPosition(),
                net.minecraft.sounds.SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.9f, 1f);
        ArenaManager.clearArenaBarriers(player, true);
        player.closeContainer();
        CombatHandler.sendHud(player);
    }

    /** ラン中のみ有効な提示・イベント状態を消す (endRun / retire / resetRunState 共通) */
    private static void clearLingeringRunState(ServerPlayer player) {
        player.setData(ModAttachments.OFFER.get(), "");
        player.setData(ModAttachments.PENDING_BOONS.get(), 0);
        player.setData(ModAttachments.RELIC_OFFER.get(), "");
        player.setData(ModAttachments.PASSIVE_OFFER.get(), "");
        player.setData(ModAttachments.SHOP.get(), "");
        player.setData(ModAttachments.EVENT_DONE.get(), 0);
        player.setData(ModAttachments.MUTATION.get(), "");
        player.setData(ModAttachments.DUNGEON.get(), "");
        player.setData(ModAttachments.FATE_MIST.get(), 0L);
        player.setData(ModAttachments.FATE_TIME.get(), 0L);
        player.setData(ModAttachments.TRAPS.get(), "");
        player.setData(ModAttachments.DESTRUCT.get(), "");
        // 祝福・遺物・技能・祭壇効果はラン依存 (次の出撃に持ち越さない)
        player.setData(ModAttachments.BOONS.get(), "");
        player.setData(ModAttachments.RELICS.get(), "");
        player.setData(ModAttachments.PASSIVES.get(), "");
        player.setData(ModAttachments.HARVEST.get(), 0);
        player.setData(ModAttachments.SCYTHE.get(), 0);
        player.setData(ModAttachments.SHRINE_FATE.get(), "");
        player.setData(ModAttachments.SHRINE_UNTIL.get(), 0L);
        BOON_CACHE.remove(player.getUUID());
        SubSkills.clear(player);
    }

    /** 潜行リザルト (踏破・撤退時のまとめ) */
    public static void showRunSummary(ServerPlayer player, boolean cleared) {
        showRunSummary(player, cleared, false, boonsOf(player).size(), relicsOf(player).size(),
                passivesOf(player).size());
    }

    /** 潜行リザルト (獲得内容は事前に集計して渡す) */
    public static void showRunSummary(ServerPlayer player, boolean cleared, boolean defeated,
                                      int boons, int relics, int passives) {
        int floor = player.getData(ModAttachments.FLOOR.get());
        int kills = player.getData(ModAttachments.KILLS.get());
        int bestCombo = player.getData(ModAttachments.BEST_COMBO.get());
        int dmg = player.getData(ModAttachments.DMG_DEALT.get());
        int score = calcScore(player, cleared);
        String mode = player.getData(ModAttachments.MODE.get());
        String diff = player.getData(ModAttachments.DIFF.get());
        player.sendSystemMessage(Component.literal("§8§m                                        "));
        player.sendSystemMessage(Component.literal(cleared
                ? "§6§l潜行リザルト §a(踏破)"
                : defeated ? "§6§l潜行リザルト §c(敗北)" : "§6§l潜行リザルト §7(撤退)"));
        player.sendSystemMessage(Component.literal("§7到達 §f第" + floor + "層 §8[" + mode + "/" + diff + "]"
                + " §7撃破 §f" + kills + "体"));
        player.sendSystemMessage(Component.literal("§7最大コンボ §f" + bestCombo
                + " §7総与ダメージ §f" + dmg));
        player.sendSystemMessage(Component.literal("§7祝福 §f" + boons + "種"
                + " §7遺物 §f" + relics + "個"
                + " §7技能 §f" + passives + "個"));
        player.sendSystemMessage(Component.literal("§6スコア §e" + score));
        showPersonalBest(player, score, floor);
        showNextGoals(player);
        if (!defeated) {
            player.sendSystemMessage(Component.literal(
                    "§7次は §f/abyss start §7で再出撃 (§f/abyss keep §7で装備を継承)"));
        }
    }

    /** 自己ベストとの比較。更新したら画面中央でも祝う */
    private static void showPersonalBest(ServerPlayer player, int score, int floor) {
        int bestScore = player.getData(ModAttachments.BEST_SCORE.get());
        int bestFloor = player.getData(ModAttachments.BEST_FLOOR.get());
        boolean newScore = score > bestScore;
        boolean newFloor = floor > bestFloor;
        if (newScore) player.setData(ModAttachments.BEST_SCORE.get(), score);
        if (newFloor) player.setData(ModAttachments.BEST_FLOOR.get(), floor);
        if (bestScore == 0 && bestFloor == 0) return;  // 初回は比べる相手がいない
        if (newScore || newFloor) {
            player.sendSystemMessage(Component.literal("§a§l自己ベスト更新！ " + (newFloor ? "§f最深 第" + floor + "層 " : "")
                    + (newScore ? "§fスコア " + score + " §7(前回 " + bestScore + ")" : "")));
            announce(player, "§a§l自己ベスト更新", newFloor ? "§f最深 第" + floor + "層" : "§fスコア " + score);
        } else {
            player.sendSystemMessage(Component.literal("§7自己ベスト: 第" + bestFloor + "層 / スコア " + bestScore
                    + " §8(あと " + (bestScore - score) + ")"));
        }
    }

    /** まだ取っていない実績から次の目標を 2 つ示す (クリックで実績一覧) */
    private static void showNextGoals(ServerPlayer player) {
        String raw = player.getData(ModAttachments.ACH.get());
        var have = new java.util.HashSet<String>();
        if (raw != null && !raw.isBlank()) have.addAll(java.util.List.of(raw.split(",")));
        int shown = 0;
        for (var a : GameData.ACHIEVEMENTS) {
            if (have.contains(a.id())) continue;
            player.sendSystemMessage(Component.literal("§e次の目標: §f" + a.title() + " §7— " + a.desc())
                    .withStyle(s -> s.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/abyss ach"))));
            if (++shown >= 2) break;
        }
    }

    /** 操作ハブに表示する進行状況 (実行中かどうかと層・残存・魂など) */
    public static ModPackets.HubSync hubStatus(ServerPlayer player) {
        boolean inRun = player.getData(ModAttachments.RUN_LOCK.get()) != 0;
        int waveTotal = player.getData(ModAttachments.WAVE_TOTAL.get());
        return new ModPackets.HubSync(inRun,
                player.getData(ModAttachments.FLOOR.get()),
                player.getData(ModAttachments.KILLS.get()),
                waveTotal,
                player.getData(ModAttachments.FLOOR_KILLS.get()),
                player.getData(ModAttachments.SOUL.get()),
                pendingBoonsOf(player),
                player.getData(ModAttachments.PORTAL_OPEN.get()),
                player.getData(ModAttachments.MODE.get()));
    }

    /** 次層への進行 (転移門の開放を確認。キー・ボタン用) */
    public static void tryNextFloor(ServerPlayer player) {
        if (!isRunLocked(player)) {
            player.sendSystemMessage(Component.literal(
                    "§c出撃していない。§7/abyss start §cで潜ってから次の層へ進もう"));
            return;
        }
        int total = player.getData(ModAttachments.WAVE_TOTAL.get());
        int kills = player.getData(ModAttachments.FLOOR_KILLS.get());
        if (player.getData(ModAttachments.PORTAL_OPEN.get()) == 0) {
            String left = total > 0 ? " (残り" + Math.max(0, total - kills) + "体)" : "";
            player.sendSystemMessage(Component.literal(
                    "§c転移門が開いていない" + left + "。層の敵を全滅させよう"));
            return;
        }
        nextFloor(player);
    }

    public static void nextFloor(ServerPlayer player) {
        String mode = player.getData(ModAttachments.MODE.get());
        int cur = player.getData(ModAttachments.FLOOR.get());
        if (cur >= 100) {
            player.sendSystemMessage(Component.literal("§7無限深淵の最深部に到達した (endless の限界)"));
            return;
        }
        int floor = cur + 1;
        // 踏破判定 (原作FINAL_FLOOR=25 / 巡礼は8層主 / 終焉の座は27単層)
        if (finishRunIfCleared(player, mode, floor)) return;
        grantFloorAchievements(player, mode, floor);
        enterFloor(player, floor);
    }

    /** 最終層を超えたかを判定し、踏破処理を行う. true = ラン終了 */
    private static boolean finishRunIfCleared(ServerPlayer player, String mode, int floor) {
        if ("bossrush".equals(mode) && floor > 8) {
            Achievements.grant(player, "rush-master");
            victory(player);
            return true;
        }
        if ("pinnacle".equals(mode) && floor > GameData.PINNACLE_FLOOR) {
            BossHandler.pinnacleVictory(player);
            return true;
        }
        if (!"endless".equals(mode) && !"bossrush".equals(mode) && !"pinnacle".equals(mode)
                && floor > GameData.FINAL_FLOOR) {
            victory(player);
            return true;
        }
        return false;
    }

    /** 層到達の実績 (10/15/35/50層) */
    private static void grantFloorAchievements(ServerPlayer player, String mode, int floor) {
        if (floor == 10) {
            if (isDaily(player)) {
                Achievements.grant(player, "daily-depth");
            }
            if (sigilsOf(player).size() >= 8) {
                Achievements.grant(player, "eight-sigils");
            }
        }
        if (floor == 15 && "inferno".equals(player.getData(ModAttachments.DIFF.get()))) {
            Achievements.grant(player, "inferno-slayer");
        }
        if (floor == 35 && "endless".equals(mode)) {
            Achievements.grant(player, "endless-diver");
        }
        if (floor == 50 && "endless".equals(mode)) {
            Achievements.grant(player, "endless-fifty");
        }
    }

    /** 層状態のリセット・未選択祝福の再提示・層移動回復・次ウェーブの開始 */
    private static void enterFloor(ServerPlayer player, int floor) {
        // 前の層の転移門・残存MOB (召喚物含む) を撤去する (次の層に残らない)
        TransferGate.close(player);
        clearAbyssMobs(player);
        SubSkills.clear(player);
        MISSING_CHECKS.remove(player.getUUID());
        player.setData(ModAttachments.FLOOR.get(), floor);
        player.setData(ModAttachments.FLOOR_KILLS.get(), 0);
        player.setData(ModAttachments.PORTAL_OPEN.get(), 0);
        // 層移動で開いていたGUI (商店など) は自動的に閉じる (前の層の状態を引きずらない)
        player.closeContainer();
        // 未選択の祝福は層移動しても絶対に消さない (原作 pendingBoons は新出撃まで保存される).
        // ここで OFFER を消すと「選択できないまま次の層に上がる」不具合の原因になったため提示だけやり直す.
        if (pendingBoonsOf(player) > 0
                || !player.getData(ModAttachments.OFFER.get()).isBlank()) {
            player.sendSystemMessage(Component.literal(
                    "§e◆ レベルアップの祝福が未選択だ (" + Math.max(1, pendingBoonsOf(player)) + "件)"));
            BoonHandler.resendBoonOffer(player);
        }
        player.setData(ModAttachments.EVENT_DONE.get(), 0);
        player.setData(ModAttachments.SHOP.get(), "");
        player.setData(ModAttachments.TRAPS.get(), "");
        player.setData(ModAttachments.DESTRUCT.get(), "");
        // 層移動回復 (飢餓の呪印で減衰). 日替わり「乾ききった迷宮」では回復なし
        boolean noHeal = isDaily(player) && dailyMod() != null && dailyMod().noFloorHeal();
        if (!noHeal) heal(player, player.getMaxHealth() * 0.25);
        else player.sendSystemMessage(Component.literal("§e乾ききった迷宮: 層移動の回復なし"));
        ArenaManager.refreshArena(player, floor);
        spawnWave(player, floor);
        var zone = GameData.zoneForFloor(floor);
        // 層の始まりは画面中央に大きく出す (チャットに流すと戦闘中に見落とす)
        announce(player, (floor % 5 == 0 ? "§4§l" : "§f§l") + "第" + floor + "層", floorKindText(floor, zone.name()));
    }

    /** ウェーブ湧き: 原作式 waveTotal = 9 + floor*2.4 をMC向けに圧縮. 敵の抽選・能力値は Enemies に委譲 */
    public static void spawnWave(ServerPlayer player, int floor) {
        spawnWave(player, floor, true);
    }

    /** rollFloor=true: 層の開始 (異変を抽選). false: 追加の襲来 (同じ層の異変を維持) */
    public static void spawnWave(ServerPlayer player, int floor, boolean rollFloor) {
        ServerLevel level = (ServerLevel) player.level();
        if (rollFloor) {
            rollMutation(player, floor);
            rollDungeon(player);
        }
        var scale = Enemies.scaleFor(player, floor);
        boolean bossFloor = floor % 5 == 0 || isBossrush(player);
        // 無限深淵の 28 層は超越者 (原作 ASCENSION_FLOOR) の決戦層
        boolean ascensionFloor = "endless".equals(player.getData(ModAttachments.MODE.get()))
                && floor == GameData.ASCENSION_FLOOR;
        var rand = player.getRandom();
        var mut = currentMutation(player);
        WavePlan plan = planWave(player, floor, bossFloor, ascensionFloor, mut,
                GameData.eliteChance(floor, sigilsOf(player)));

        announceWaveEnvironment(player, floor, rollFloor, mut);
        updateWaveTotal(player, plan.count(), plan.bossFloor(), rollFloor);
        BlockPos center = spawnCenter(player);
        spawnMobRing(player, level, center, floor, plan, scale, rand);
        spawnBossOrEvent(player, level, center, floor, scale, plan, rollFloor, rand);
        spawnWarden(player, level, center, floor, scale, plan.bossFloor(), rollFloor, rand);
        // 追加ウェーブで罠・破壊物を置き直すと、既存の位置データが上書きされて
        // 解除できなくなるため、層開始時だけ配置する
        if (rollFloor) ArenaManager.placeHazards(player, level, center, floor);
    }

    /** 湧き数・エリート率の決定 (異変・地相・日替わり・弾幕モードの倍率を集約) */
    private record WavePlan(int count, double eliteChance, boolean bossFloor, boolean ascensionFloor) {}

    private static WavePlan planWave(ServerPlayer player, int floor, boolean bossFloor,
                                     boolean ascensionFloor, GameData.Mutation mut, double eliteChance) {
        double spawnMul = mut != null ? mut.spawn() : 1.0;
        var dun = currentDungeon(player);
        if (dun != null) spawnMul *= dun.spawn();
        if (isDaily(player)) {
            var dm = dailyMod();
            if (dm != null) {
                spawnMul *= dm.spawn();
                eliteChance = Math.min(0.9, eliteChance * dm.elite());
            }
        }
        int count = bossFloor ? 4 + floor / 2 : Math.min(24, 5 + (int) (floor * 1.6));
        count = Math.min(40, (int) Math.round(count * spawnMul));
        // 弾幕の獄: 敵の群れが濃くなる (被弾軽減・ゲージ増加と引き換え)
        if ("danmaku".equals(player.getData(ModAttachments.MODE.get()))) {
            count = Math.min(48, (int) Math.round(count * 1.5));
        }
        if (mut != null && mut.eliteRate() != 1.0) {
            eliteChance = Math.min(0.9, eliteChance * mut.eliteRate());
        }
        return new WavePlan(count, eliteChance, bossFloor, ascensionFloor);
    }

    /** 画面中央のタイトル告知 (表示 1.5 秒・前後にフェード) */
    static void announce(ServerPlayer player, String title, String subtitle) {
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(6, 30, 10));
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket(Component.literal(subtitle)));
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(Component.literal(title)));
    }

    /** 層の種類の一言 (層主・番人・区域名)。層の開始と次層の予告で使う */
    static String floorKindText(int floor, String zoneName) {
        if (floor % 5 == 0) return "§c層主が待ち構える";
        if (GameData.isWardenFloor(floor)) return "§6番人が現れる層 §7[" + zoneName + "]";
        return "§7[" + zoneName + "]";
    }

    /** 層開始時の環境告知: 闇の迷宮・区域 (5層ごとに変わる深層帯) */
    private static void announceWaveEnvironment(ServerPlayer player, int floor,
                                                boolean rollFloor, GameData.Mutation mut) {
        if (rollFloor && mut != null && mut.darkness()) {
            // 闇の迷宮: 視界を塞ぐ (盲目は長めに付与し、層の間は持続させる)
            player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 20 * 60 * 5, 0, false, false));
        }
        if (rollFloor) {
            var zone = GameData.zoneForFloor(floor);
            player.sendSystemMessage(Component.literal("§7《区域 — " + zone.name() + "》" + zone.desc()));
            if (zone.emberRain()) {
                player.sendSystemMessage(Component.literal("§c溶鉄の炉: 火の粉が降り注ぐ！"));
            }
        }
    }

    /** ウェーブ総数の更新 (追加の襲来は加算. 層開始時はボス1体分も含める) */
    private static void updateWaveTotal(ServerPlayer player, int count, boolean bossFloor, boolean rollFloor) {
        if (rollFloor) {
            player.setData(ModAttachments.WAVE_TOTAL.get(), count + (bossFloor ? 1 : 0));
        } else {
            player.setData(ModAttachments.WAVE_TOTAL.get(),
                    player.getData(ModAttachments.WAVE_TOTAL.get()) + count);
        }
    }

    /** 実際に湧けた数に合わせてノルマを増減する (0未満にはしない) */
    public static void addWaveTotal(ServerPlayer player, int delta) {
        if (delta == 0) return;
        int next = Math.max(0, player.getData(ModAttachments.WAVE_TOTAL.get()) + delta);
        player.setData(ModAttachments.WAVE_TOTAL.get(), next);
    }

    /**
     * 層クリア対象のMOBが死んだときの共通処理。倒したのがプレイヤーでなくても
     * (自爆・日光・落下・召喚物の巻き込み等) 進行度を必ず1つ進める。
     * @return ノルマの所有者 (オンラインの実行中プレイヤー)。対象外なら null
     */
    public static ServerPlayer onWaveMobDeath(Mob dead) {
        if (!Enemies.isWaveMob(dead)) return null;
        ServerPlayer owner = waveOwnerOnline(dead);
        if (owner == null) return null;
        if (owner.getData(ModAttachments.RUN_LOCK.get()) == 0
                || owner.getData(ModAttachments.PORTAL_OPEN.get()) != 0) {
            return owner;
        }
        int total = owner.getData(ModAttachments.WAVE_TOTAL.get());
        int kills = owner.getData(ModAttachments.FLOOR_KILLS.get());
        if (total > 0 && kills < total) {
            owner.setData(ModAttachments.FLOOR_KILLS.get(), kills + 1);
        }
        CombatHandler.sendHudSoon(owner);
        return owner;
    }

    /** wave MOB の所有者をオンラインから探す (所有者タグが無い旧データは近傍プレイヤー) */
    private static ServerPlayer waveOwnerOnline(Mob dead) {
        if (!(dead.level() instanceof ServerLevel level)) return null;
        java.util.UUID id = Enemies.waveOwner(dead);
        if (id != null) return level.getServer().getPlayerList().getPlayer(id);
        var nearest = level.getNearestPlayer(dead.getX(), dead.getY(), dead.getZ(), 64, false);
        return nearest instanceof ServerPlayer sp ? sp : null;
    }

    /** アリーナ周辺でまだ生きているノルマ対象 (召喚物は含めない) */
    private static List<Mob> aliveWaveMobs(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) return List.of();
        BlockPos center = ArenaManager.arenaCenterOf(player);
        AABB box = center != null
                ? new AABB(center).inflate(96)
                : player.getBoundingBox().inflate(96);
        java.util.UUID id = player.getUUID();
        return level.getEntitiesOfClass(Mob.class, box, e -> {
            if (!e.isAlive() || e.isRemoved() || !Enemies.isWaveMob(e)) return false;
            java.util.UUID owner = Enemies.waveOwner(e);
            return owner == null || owner.equals(id);
        });
    }

    /** 現在アリーナに実体として残っているノルマ対象の数 (/abyss status 用) */
    public static int aliveWaveMobCount(ServerPlayer player) {
        return aliveWaveMobs(player).size();
    }

    /**
     * 毎秒のウェーブ整合性チェック。予定数と実体数を突き合わせて補正し、
     * 全滅しているのに門が開かない (取りこぼし) 状態を必ず解消する。
     */
    public static void tickWaveProgress(ServerPlayer player) {
        if (player.getData(ModAttachments.RUN_LOCK.get()) == 0) return;
        if (player.getData(ModAttachments.PORTAL_OPEN.get()) != 0) return;
        if (!(player.level() instanceof ServerLevel)) return;
        int total = player.getData(ModAttachments.WAVE_TOTAL.get());
        int kills = player.getData(ModAttachments.FLOOR_KILLS.get());
        int alive = aliveWaveMobs(player).size();
        if (total > 0 && kills >= total && alive == 0) {
            MISSING_CHECKS.remove(player.getUUID());
        }
        if (total <= 0) {
            if (alive > 0) {
                // ノルマ未設定のまま敵だけいる: 実体数をノルマにする
                player.setData(ModAttachments.WAVE_TOTAL.get(), alive);
                return;
            }
            // ウェーブが空のまま進めなくなるのを避ける (生成失敗などの保険)
            player.setData(ModAttachments.WAVE_TOTAL.get(), 1);
            player.setData(ModAttachments.FLOOR_KILLS.get(), 1);
            player.sendSystemMessage(Component.literal("§7敵の気配がないため転移門を開放した"));
            openPortalIfCleared(player);
            return;
        }
        int expected = Math.max(0, total - kills);
        if (alive < expected) {
            // Creeper の自爆や /kill など LivingDeathEvent を経由しない消滅を討伐として補正する。
            // ただしチャンク外れの一瞬の取りこぼしで早期開放しないよう、3秒連続で不足した時だけ補正する。
            int streak = MISSING_CHECKS.merge(player.getUUID(), 1, Integer::sum);
            if (streak < 3) return;
            int missing = expected - alive;
            kills = Math.min(total, kills + missing);
            player.setData(ModAttachments.FLOOR_KILLS.get(), kills);
            MISSING_CHECKS.remove(player.getUUID());
        } else {
            MISSING_CHECKS.remove(player.getUUID());
            if (alive > expected) {
                // 予定より多いノルマ対象がいる (イベント湧きの取りこぼし等) は実体数までノルマを増やす
                total = kills + alive;
                player.setData(ModAttachments.WAVE_TOTAL.get(), total);
            }
        }
        if (alive == 0 && kills >= total) {
            openPortalIfCleared(player);
        }
    }

    /**
     * ノルマ達成かつ場内にノルマ対象が1体もいないときだけ門を開く。
     * 討伐数と実体数の両方を見るため、数え漏れでも早期開放にならない。
     */
    public static void openPortalIfCleared(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) return;
        if (player.getData(ModAttachments.RUN_LOCK.get()) == 0) return;
        if (player.getData(ModAttachments.PORTAL_OPEN.get()) != 0) return;
        int total = player.getData(ModAttachments.WAVE_TOTAL.get());
        if (total <= 0) return;
        if (player.getData(ModAttachments.FLOOR_KILLS.get()) < total) return;
        if (!aliveWaveMobs(player).isEmpty()) return;

        // 門の設置に成功してからフラグを立てる (設置失敗で進行不能になるのを防ぐ)
        if (!TransferGate.open(player, level)) {
            player.sendSystemMessage(Component.literal(
                    "§c転移門の設置場所を確保できなかった。少し移動すると再試行する"));
            return;
        }
        player.setData(ModAttachments.PORTAL_OPEN.get(), 1);
        MISSING_CHECKS.remove(player.getUUID());
        int nextFloor = player.getData(ModAttachments.FLOOR.get()) + 1;
        announce(player, "§a§l層クリア", "§f次は第" + nextFloor + "層 — "
                + floorKindText(nextFloor, GameData.zoneForFloor(nextFloor).name()));
        player.sendSystemMessage(Component.literal("§a◆ 転移門が開いた！ 門をくぐって次の層へ ")
                .append(Component.literal("§b[次の層へ進む]").withStyle(s -> s
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/abyss next"))
                        .withUnderlined(true))));
        level.playSound(null, player.blockPosition(),
                SoundEvents.PORTAL_TRIGGER, SoundSource.PLAYERS, 0.6f, 1.2f);
        FloorEvents.offerEvent(player);
        // 層の締め前に未選択の祝福を確実に提示 (消える前に選ばせる)
        if (pendingBoonsOf(player) > 0
                && player.getData(ModAttachments.OFFER.get()).isBlank()) {
            player.sendSystemMessage(Component.literal(
                    "§e◆ レベルアップの祝福が未選択だ (" + pendingBoonsOf(player) + "件)"));
            BoonHandler.offerBoons(player);
        } else if (!player.getData(ModAttachments.OFFER.get()).isBlank()) {
            BoonHandler.resendBoonOffer(player);
        }
        CombatHandler.sendHudSoon(player);
    }

    /** 湧き中心はアリーナ中心 (プレイヤー位置だと場外に湧くため) */
    private static BlockPos spawnCenter(ServerPlayer player) {
        BlockPos arena = ArenaManager.arenaCenterOf(player);
        return arena != null ? arena : player.blockPosition();
    }

    /** 円周上に通常MOBを配置する (エリート・悪夢化の抽選込み) */
    private static void spawnMobRing(ServerPlayer player, ServerLevel level, BlockPos center, int floor,
                                     WavePlan plan, Enemies.Scale scale, RandomSource rand) {
        int count = plan.count();
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            try {
                double ang = (Math.PI * 2 * i) / count;
                int sx = center.getX() + (int) (Math.cos(ang) * 14);
                int sz = center.getZ() + (int) (Math.sin(ang) * 14);
                int sy = ArenaManager.safeSpawnY(level, sx, sz, center.getY() + 1);
                var spec = Enemies.pickSpec(floor, i, rand);
                Mob mob = Enemies.create(level, spec);
                mob.setPos(sx + 0.5, sy, sz + 0.5);
                // 門は耐久が高い (原作の門は壊すまで増援し続ける)
                double extra = spec.role() == Enemies.Role.GATE ? Enemies.GATE_HP_MULT : 1.0;
                Enemies.apply(mob, spec, scale, extra);
                if (spec.role() == Enemies.Role.NORMAL && rand.nextDouble() < plan.eliteChance()) {
                    Enemies.makeElite(mob);
                    // 悪夢化: 無限深淵の深層 (NIGHTMARE_MIN_FLOOR 以降) のエリートは確率で悪夢になる
                    if (floor >= NIGHTMARE_MIN_FLOOR
                            && "endless".equals(player.getData(ModAttachments.MODE.get()))
                            && rand.nextDouble() < NIGHTMARE_CHANCE) {
                        Enemies.makeNightmare(mob);
                    }
                }
                Enemies.markWaveMob(player, mob);
                Enemies.tagByRole(mob, spec);
                mob.setTarget(player);
                if (level.addFreshEntity(mob)) spawned++;
            } catch (RuntimeException ex) {
                // 1体の生成失敗でウェーブ全体を止めない (失敗分はノルマから除外する)
                AbyssalLootMod.LOGGER.warn("深淵MOBの生成に失敗したためノルマから除外する", ex);
            }
        }
        // 実際に湧けた数だけをノルマにする (生成失敗で「残り1体」が永久に残るのを防ぐ)
        addWaveTotal(player, spawned - count);
    }

    /** 層主・超越者・中盤イベントのいずれかを発生させる */
    private static void spawnBossOrEvent(ServerPlayer player, ServerLevel level, BlockPos center, int floor,
                                         Enemies.Scale scale, WavePlan plan, boolean rollFloor,
                                         RandomSource rand) {
        // 追加ウェーブ (rollFloor=false) ではボス・中盤イベントを再発生させない。
        // ここでボスを増やすとノルマ加算とズレるため、層開始時だけに限定する。
        if (!rollFloor) return;
        if (plan.bossFloor()) {
            BossHandler.spawnFloorBoss(player, level, center, floor, scale);
        } else if (plan.ascensionFloor()) {
            BossHandler.spawnAscensionBoss(player, level, center, scale);
        } else if (rand.nextDouble() < 0.45) {
            // 層の中盤イベント (原作 RANDOM_EVENTS). ボス層以外で45%
            FloorEvents.triggerRandomEvent(player, level, center, floor);
        }
    }

    /** 番人 (原作 WARDENS: ボス層でない 3/8 層のミニボス) */
    private static void spawnWarden(ServerPlayer player, ServerLevel level, BlockPos center, int floor,
                                    Enemies.Scale scale, boolean bossFloor, boolean rollFloor,
                                    RandomSource rand) {
        if (!rollFloor || bossFloor || !GameData.isWardenFloor(floor)) return;
        var w = GameData.WARDENS.get(rand.nextInt(GameData.WARDENS.size()));
        Mob warden = (Mob) Enemies.wardenMob().create(level, EntitySpawnReason.EVENT);
        if (warden == null) return;
        int sy = ArenaManager.safeSpawnY(level, center.getX(), center.getZ() + 10, center.getY() + 1);
        warden.setPos(center.getX() + 0.5, sy, center.getZ() + 10.5);
        Enemies.apply(warden, Enemies.byId("golem"), scale, 1.0);
        Enemies.makeWarden(warden, w);
        Enemies.markWaveMob(player, warden);
        warden.setTarget(player);
        if (!level.addFreshEntity(warden)) return;
        addWaveTotal(player, 1);
        player.sendSystemMessage(Component.literal(
                "§c◆ 番人出現 — " + w.name() + "「" + w.flavor() + "」"));
    }

    public static void compass(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) return;
        if (!relicFlagsOf(player).contains("compass")) {
            player.sendSystemMessage(Component.literal("§c深羅針盤を持っていない (遺物で取得)"));
            return;
        }
        var pos = player.position();
        var target = level.getEntitiesOfClass(Mob.class,
                new AABB(pos.x - 64, pos.y - 32, pos.z - 64,
                        pos.x + 64, pos.y + 32, pos.z + 64),
                e -> e.isAlive() && (e.getTags().contains(Enemies.WARDEN_TAG)
                        || Enemies.isElite(e)
                        // containsKey は synchronizedMap でスレッドセーフかつ O(1) (旧実装は keySet を毎回 stream 走査)
                        || BOSS_BARS.containsKey(e))).stream()
                .min(Comparator.comparingDouble(e -> e.position().distanceTo(pos)))
                .orElse(null);
        if (target == null) {
            player.sendSystemMessage(Component.literal("§7近くに強敵はいない"));
            return;
        }
        target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 200, 0, false, false));
        double dx = target.getX() - player.getX();
        double dz = target.getZ() - player.getZ();
        player.sendSystemMessage(Component.literal(String.format(
                "§b羅針盤が指し示す: %s (%.0fm %s)",
                target.getName().getString(), Math.sqrt(dx * dx + dz * dz), dirName(dx, dz))));
    }

    private static String dirName(double dx, double dz) {
        double ang = Math.toDegrees(Math.atan2(-dx, dz));
        if (ang < 0) ang += 360;
        String[] dirs = {"南", "南西", "西", "北西", "北", "北東", "東", "南東", "南"};
        return dirs[(int) Math.round(ang / 45)];
    }

    /** 防具変更検出用 (UUID -> 4部位の署名) */
    private static final Map<UUID, String> ARMOR_SIG = new HashMap<>();

    /** ログアウトで防具署名・ステータスキャッシュを掃除 (CombatHandler.onPlayerLoggedOut から呼ぶ) */
    static void onLogout(ServerPlayer player) {
        ARMOR_SIG.remove(player.getUUID());
        BOON_CACHE.remove(player.getUUID());
        MISSING_CHECKS.remove(player.getUUID());
        StatCalc.invalidateCaches(player);
        // バーに古い ServerPlayer を握らせたままにしない (再ログインは新しいインスタンスになる)
        synchronized (BOSS_BARS) {
            BOSS_BARS.values().forEach(bar -> bar.removePlayer(player));
        }
        PARKED_BOSS_BARS.values().forEach(bar -> bar.removePlayer(player));
    }

    /** ログインで、自分のウェーブのボスのバーを出し直す (ボス戦の途中で抜けて戻った場合) */
    static void onLogin(ServerPlayer player) {
        synchronized (BOSS_BARS) {
            for (var e : BOSS_BARS.entrySet()) {
                if (player.getUUID().equals(Enemies.waveOwner(e.getKey()))) e.getValue().addPlayer(player);
            }
        }
    }

    /** チャンクの再ロードで戻ったボスにバーを付け替え、持ち主がいればバーを見せる */
    static void reattachBossBar(Monster boss) {
        var bar = PARKED_BOSS_BARS.remove(boss.getUUID());
        if (bar == null) return;
        BOSS_BARS.put(boss, bar);
        UUID owner = Enemies.waveOwner(boss);
        var server = boss.level().getServer();
        if (owner != null && server != null) {
            ServerPlayer p = server.getPlayerList().getPlayer(owner);
            if (p != null) bar.addPlayer(p);
        }
    }

    /** サーバー停止時に呼ぶ (前のワールドの Monster やキャッシュを次のワールドへ持ち越さない) */
    static void reset() {
        synchronized (BOSS_BARS) {
            BOSS_BARS.values().forEach(ServerBossEvent::removeAllPlayers);
            BOSS_BARS.clear();
        }
        PARKED_BOSS_BARS.values().forEach(ServerBossEvent::removeAllPlayers);
        PARKED_BOSS_BARS.clear();
        BOON_CACHE.clear();
        MISSING_CHECKS.clear();
        ARMOR_SIG.clear();
    }

    private static String armorSig(ServerPlayer player) {
        // NBT→文字列変換は高価 (毎秒×4部位) のため、ItemStack のハッシュで変更を検出する
        // (hash は全コンポーネントを走査するがコピー・文字列化より大幅に軽い)
        var sb = new StringBuilder();
        for (var slot : new EquipmentSlot[]{
                EquipmentSlot.HEAD,
                EquipmentSlot.CHEST,
                EquipmentSlot.LEGS,
                EquipmentSlot.FEET}) {
            var st = player.getItemBySlot(slot);
            if (!sb.isEmpty()) sb.append("|");
            sb.append(BuiltInRegistries.ITEM.getKey(st.getItem()));
            sb.append(':').append(st.hashCode());
        }
        return sb.toString();
    }

    /** 防具の着脱を検出し、変わっていればステータスを再計算する (初回は署名の記録のみ) */
    private static void tickArmorChange(ServerPlayer player) {
        String sig = armorSig(player);
        String prev = ARMOR_SIG.get(player.getUUID());
        if (prev == null) {
            ARMOR_SIG.put(player.getUUID(), sig);
        } else if (!prev.equals(sig)) {
            ARMOR_SIG.put(player.getUUID(), sig);
            GameData.HeroClass cls = GameData.HeroClass.byId(player.getData(ModAttachments.HERO_CLASS.get()));
            StatCalc.applyClass(player, cls, player.getData(ModAttachments.LEVEL.get()), true);
            player.displayClientMessage(Component.literal("§b防具を変更: ステータス再計算"), true);
        }
    }

    /**
     * 深獄の呼吸: 試練外でも高度0未満 (バニラの地下) に潜ると魂が漂ってくる.
     * レベルアップに繋がるので、洞窟探索自体が冒険の足場になる.
     */
    private static void tickWildSoulGain(ServerPlayer player) {
        if (!isRunLocked(player) && player.getY() < 0) {
            addGauge(player, 1);
        }
    }

    /** 生活属性: 採掘=保持ツールで掘削加速 / 跳躍=常時跳躍力 (40tickごとに更新) */
    private static void tickLifeAttributes(ServerPlayer player, long t) {
        if (t % 40 != 0) return;
        double mine = StatCalc.attrEff(player, 8);
        if (mine > 0 && ModItems.isTool(player.getMainHandItem().getItem())) {
            player.addEffect(new MobEffectInstance(MobEffects.HASTE, 70,
                    Math.min(2, (int) (mine / 10)), false, false));
        }
        double jump = StatCalc.attrEff(player, 9);
        if (jump > 0) {
            player.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 70,
                    Math.min(2, (int) (jump / 12)), false, false));
        }
    }

    /** 防具スキル (tick系)。兜: 危険感知・水の加護・炉火 / 脚: 羽毛 / 靴: 跳上げ・磁石 / 鎧: 聖盾 */
    private static void tickArmorSkills(ServerPlayer player, ServerLevel level, long t) {
        tickHelmSkills(player, level, t);
        tickLegSkills(player);
        tickFeetSkills(player, level, t);
        tickChestSkills(player, t);
    }

    /** 兜スキル: 危険感知・水の加護・炉火 */
    private static void tickHelmSkills(ServerPlayer player, ServerLevel level, long t) {
        var helm = player.getItemBySlot(EquipmentSlot.HEAD);
        var helmSkill = GearData.skillOf(helm);
        if ("h_danger".equals(helmSkill) && t % 40 == 0) {
            for (Mob m : level.getEntitiesOfClass(Mob.class,
                    player.getBoundingBox().inflate(10), e -> e.isAlive())) {
                m.addEffect(new MobEffectInstance(MobEffects.GLOWING, 60, 0, false, false));
            }
        }
        if ("h_breath".equals(helmSkill) && player.isInWater()
                && !player.hasEffect(MobEffects.WATER_BREATHING)) {
            player.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 240, 0, false, false));
        }
        // 兜スキル「炉火の兜」: 炎上を自動的に鎮める
        if ("h_warmth".equals(helmSkill) && player.isOnFire()) {
            player.setRemainingFireTicks(0);
            level.sendParticles(ParticleTypes.SMOKE, player.getX(), player.getY() + 1, player.getZ(),
                    8, 0.4, 0.6, 0.4, 0.05);
        }
    }

    /** 脚スキル「羽毛の脚」: 常時緩降下 */
    private static void tickLegSkills(ServerPlayer player) {
        var legs = player.getItemBySlot(EquipmentSlot.LEGS);
        if ("l_feather".equals(GearData.skillOf(legs))
                && player.getDeltaMovement().y < -0.1
                && !player.hasEffect(MobEffects.SLOW_FALLING)) {
            player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 120, 0, false, false));
        }
    }

    /** 靴スキル: 跳上げ・磁石 */
    private static void tickFeetSkills(ServerPlayer player, ServerLevel level, long t) {
        var feet = player.getItemBySlot(EquipmentSlot.FEET);
        // 靴スキル「跳上げの靴」: 常時跳躍力II
        if ("b_charge".equals(GearData.skillOf(feet))
                && !player.hasEffect(MobEffects.JUMP_BOOST) && t % 40 == 0) {
            player.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 240, 1, false, false));
        }
        // 靴スキル「磁石の靴」: 8m内の落とし物を吸い寄せる (2秒ごと)
        if ("b_magnet".equals(GearData.skillOf(feet)) && t % 40 == 0) {
            Vec3 pos = player.position();
            for (ItemEntity it : level.getEntitiesOfClass(ItemEntity.class,
                    player.getBoundingBox().inflate(8), e -> e.isAlive() && !e.hasPickUpDelay())) {
                Vec3 d = pos.subtract(it.position());
                if (d.lengthSqr() > 1) {
                    it.setDeltaMovement(d.normalize().scale(0.35));
                    it.setNoPickUpDelay();
                }
            }
        }
    }

    /** 鎧スキル「聖盾」: 吸収効果 (バリア) を定期付与 */
    private static void tickChestSkills(ServerPlayer player, long t) {
        var chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if ("c_aegis".equals(GearData.skillOf(chest))
                && !player.hasEffect(MobEffects.ABSORPTION) && t % 100 == 0) {
            player.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 400, 1, false, false));
        }
    }

    /** 巨躯の刻印・接辞のHP回復 (1秒ごと) と祭壇「試練」の毎秒2損耗 */
    private static void tickRegenAndShrine(ServerPlayer player, ServerLevel level, long t) {
        double regen = boonLv(player, "hp") * 0.6 + StatCalc.affixOf(player, "regenFlat")
                + StatCalc.extraStat(player, "regenFlat") + StatCalc.attrEff(player, 6) * 0.15;
        if (regen > 0 && t % 20 == 0) {
            heal(player, regen);
        }
        if ("scourge".equals(activeShrine(player)) && t % 20 == 0 && player.getHealth() > 3) {
            player.hurtServer(level, level.damageSources().magic(), 2f);
        }
    }

    /** 氷結の深層: 滑走 (移動方向に慣性が付く) */
    private static void tickZoneSlip(ServerPlayer player, long t) {
        var zone = GameData.zoneForFloor(Math.max(1, player.getData(ModAttachments.FLOOR.get())));
        if (zone.slip() <= 0 || t % 10 != 0 || !player.onGround()) return;
        var mv = player.getDeltaMovement();
        if (mv.horizontalDistanceSqr() > 0.01) {
            player.push(mv.x * 0.12, 0, mv.z * 0.12);
        }
    }

    /** 遺物の常時効果: 呪杯 (最大HP1%損耗) / 巨人の欲 (欠片をHPへ変換) */
    private static void tickRelicUpkeep(ServerPlayer player, ServerLevel level, long t) {
        var flags = relicFlagsOf(player);
        // 呪杯: 常にHPが削れ続ける (2秒ごとに最大HP1%)
        if (flags.contains("chalice") && t % 40 == 0) {
            float dmg = (float) (player.getMaxHealth() * 0.01);
            if (player.getHealth() > dmg + 1) {
                player.hurtServer(level, level.damageSources().magic(), dmg);
            }
        }
        // 巨人の欲: 45秒ごとに欠片の半分がHPに変わる (欠片1=HP4)
        if (flags.contains("greed") && t % 900 == 0) {
            int have = FloorEvents.countShards(player);
            if (have >= 2) {
                int half = have / 2;
                if (FloorEvents.takeShards(player, half)) {
                    heal(player, half * 4);
                    player.sendSystemMessage(Component.literal("§6巨人の欲: 欠片-" + half + " → HP回復"));
                }
            }
        }
    }

    /** 区域の環境効果: 溶鉄の炉 (火の粉) / 虚無の心臓 (引き寄せ) */
    private static void tickZoneHazards(ServerPlayer player, ServerLevel level, long t) {
        if (t % 200 != 0) return;
        var zone = GameData.zoneForFloor(Math.max(1, player.getData(ModAttachments.FLOOR.get())));
        // 溶鉄の炉: 火の粉 (10秒ごとに小ダメージ+発火演出)
        if (zone.emberRain()) {
            level.sendParticles(ParticleTypes.FLAME, player.getX(), player.getY() + 2, player.getZ(),
                    12, 3, 1, 3, 0.05);
            if (player.getRandom().nextFloat() < 0.5) {
                player.setRemainingFireTicks(20);
            }
        }
        // 虚無の心臓: 中心への引き寄せ (10秒ごとに軽く引く)
        if (zone.voidPull() > 0) {
            // アリーナ中心は出撃地とずれるため、近傍の敵を寄せる演出に留める
            var mobs = level.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(24),
                    e -> e.isAlive());
            for (var m : mobs) {
                var v = new Vec3(
                        player.getX() - m.getX(), 0, player.getZ() - m.getZ()).normalize().scale(0.6);
                m.push(v.x, 0, v.z);
            }
            level.sendParticles(ParticleTypes.PORTAL, player.getX(), player.getY() + 1, player.getZ(),
                    16, 4, 2, 4, 0.1);
        }
    }

    /** 遺物・区域の毎秒処理 (呪杯の代償・巨人の欲・溶鉄の炉・虚無の心臓) */
    public static void tickRunEffects(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level) || !player.isAlive()) return;
        tickArmorChange(player);
        long t = level.getGameTime();
        tickWildSoulGain(player);
        // 生活属性: 採掘=保持ツールで掘削加速 / 跳躍=常時跳躍力 (40tickごとに更新)
        tickLifeAttributes(player, t);
        tickArmorSkills(player, level, t);
        tickRegenAndShrine(player, level, t);
        tickZoneSlip(player, t);
        tickRelicUpkeep(player, level, t);
        tickZoneHazards(player, level, t);
    }

    /** ステータスGUI用: showStatus と同じ内容の行リスト */
    public static List<String> statusLines(ServerPlayer player) {
        GameData.HeroClass cls = GameData.HeroClass.byId(player.getData(ModAttachments.HERO_CLASS.get()));
        GameData.WeaponStyle style = ModItems.styleOf(player.getMainHandItem().getItem());
        int[] a = StatCalc.attrsOf(player);
        var out = new ArrayList<String>();
        out.add(String.format("§6[%s %s Lv%d] §f第%d層[%s/%s]",
                cls.name, cls.title, player.getData(ModAttachments.LEVEL.get()),
                player.getData(ModAttachments.FLOOR.get()),
                player.getData(ModAttachments.MODE.get()), player.getData(ModAttachments.DIFF.get())));
        if (player.getData(ModAttachments.RUN_LOCK.get()) != 0
                && player.getData(ModAttachments.WAVE_TOTAL.get()) > 0) {
            out.add("§7ウェーブ 討伐 §f"
                    + player.getData(ModAttachments.FLOOR_KILLS.get()) + "§7/§f"
                    + player.getData(ModAttachments.WAVE_TOTAL.get())
                    + " §8| §7実体 §f" + aliveWaveMobCount(player) + "体");
        }
        out.add(String.format("§d魂%.0f/100 §c攻撃%.1f §aHP%.0f/%.0f §e撃破%d §b奥義:%s",
                player.getData(ModAttachments.SOUL.get()),
                StatCalc.attackDamageOf(player),
                player.getHealth(), player.getMaxHealth(),
                player.getData(ModAttachments.KILLS.get()),
                style != null ? style.artName : "武器を持ってね"));
        out.add(String.format("§7属性 剛%d 韻%d 敏%d 忍%d 幸%d 集%d 活%d 技%d 採%d 跳%d",
                a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9]));
        out.add("§7適性: " + GameData.ATTR_NAMES[cls.affinityAttr()] + "★ (効果1.5倍) / 節目 10・20・30点");
        out.add(String.format("§7搦み §b射程+%.1f §b横斬り+%.1f §b連撃+%d (接辞・祝福・スキル・武器種)",
                StatCalc.reachOf(player), StatCalc.sweepOf(player), StatCalc.strikesOf(player)));
        out.add("§7祝福 " + boonsOf(player));
        out.add("§7層主 " + player.getData(ModAttachments.BOSSES.get()));
        out.add("§7区域 " + GameData.zoneForFloor(player.getData(ModAttachments.FLOOR.get())).name()
                + " §8| §7異変 " + mutationName(player.getData(ModAttachments.MUTATION.get())));
        var echo = StatCalc.activeBiomeEcho(player);
        out.add("§7地脈の共鳴 " + (echo != null ? "§b" + echo.name() + " §7(" + echo.desc() + ")" : "§8なし"));
        out.add("§7遺物 " + relicsOf(player));
        out.add("§7技能 " + passivesOf(player));
        out.add("§7実績 " + player.getData(ModAttachments.ACH.get()));
        var held = player.getMainHandItem();
        if (ModItems.styleOf(held.getItem()) != null) {
            out.addAll(GearData.compareLines(player, held));
        }
        out.add(String.format("§7スコア %d (撃破%d 与ダメ%d 最大combo%d)",
                calcScore(player, false),
                player.getData(ModAttachments.KILLS.get()),
                player.getData(ModAttachments.DMG_DEALT.get()),
                player.getData(ModAttachments.BEST_COMBO.get())));
        return out;
    }
}
