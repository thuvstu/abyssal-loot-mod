package com.abyssalloot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * 冒険中に受けたダメージを出どころ別に記録し、敗北時に「何にやられたか」と次の一手を示す。
 * 記録はメモリのみ (再起動で消えてよい)。出撃時に {@link #reset} で空にする。
 */
public final class DefeatLog {
    private DefeatLog() {}

    /** プレイヤー → (出どころ名 → 合計ダメージ) */
    private static final Map<UUID, Map<String, Float>> TAKEN = new ConcurrentHashMap<>();
    /** プレイヤー → (出どころ名 → 種類: proj / blast / magic / melee / env) */
    private static final Map<UUID, Map<String, String>> KIND = new ConcurrentHashMap<>();

    static void reset(ServerPlayer player) {
        TAKEN.remove(player.getUUID());
        KIND.remove(player.getUUID());
    }

    static void clearAll() {
        TAKEN.clear();
        KIND.clear();
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!RunManager.isRunLocked(player) || event.getNewDamage() <= 0) return;
        DamageSource src = event.getSource();
        String name = src.getEntity() != null ? src.getEntity().getDisplayName().getString()
                : src.getDirectEntity() != null ? src.getDirectEntity().getDisplayName().getString()
                : "地形・環境";
        String kind = src.is(DamageTypeTags.IS_EXPLOSION) ? "blast"
                : src.is(DamageTypeTags.IS_PROJECTILE) ? "proj"
                : src.getEntity() == null ? "env"
                : src.getDirectEntity() != src.getEntity() ? "magic" : "melee";
        TAKEN.computeIfAbsent(player.getUUID(), k -> new HashMap<>()).merge(name, event.getNewDamage(), Float::sum);
        KIND.computeIfAbsent(player.getUUID(), k -> new HashMap<>()).putIfAbsent(name, kind);
    }

    /** 敗北のふり返り: 一番の原因・割合・対策の一言・再出撃ボタン */
    static void showDefeat(ServerPlayer player) {
        Map<String, Float> taken = TAKEN.getOrDefault(player.getUUID(), Map.of());
        float total = 0;
        String top = null;
        float topDmg = 0;
        for (var e : taken.entrySet()) {
            total += e.getValue();
            if (e.getValue() > topDmg) {
                topDmg = e.getValue();
                top = e.getKey();
            }
        }
        if (top != null && total > 0) {
            int pct = Math.round(topDmg / total * 100);
            player.sendSystemMessage(Component.literal("§c一番の痛手: §f" + top + " §7(受けたダメージの " + pct + "%)"));
            String kind = KIND.getOrDefault(player.getUUID(), Map.of()).getOrDefault(top, "melee");
            player.sendSystemMessage(Component.literal("§e次の一手: §f" + tip(kind)));
        }
        player.sendSystemMessage(Component.literal("§7")
                .append(button("[もう一回潜る]", "/abyss start", "今の装備のまま第1層から出撃する", "§a§l"))
                .append(Component.literal("  "))
                .append(button("[装備を見直す]", "/abyss hub", "ハブ画面で鍛造・商店・ステータスを開く", "§b§l")));
        reset(player);
    }

    private static String tip(String kind) {
        return switch (kind) {
            case "proj" -> "撃ってくる敵が苦手。弾が来たら回避キーで横へ。射手を先に倒すと楽になる";
            case "blast" -> "爆発で削られている。点滅した敵からは離れ、近づかれる前に倒そう";
            case "magic" -> "術や召喚で削られている。召喚役・門を優先して壊そう";
            case "env" -> "地形・環境で削られている。罠や溶岩の位置に気をつけよう";
            default -> "接近戦で押し負けている。囲まれたら回避で抜け、軽減や HP の祝福を選ぼう";
        };
    }

    private static Component button(String label, String command, String hover, String style) {
        return Component.literal(style + label).withStyle(s -> s
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
    }
}
