package com.abyssalloot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 出撃準備 (クライアント専用)。職業と武器をクリックで選び、そのまま出撃する。
 * 出撃は {@code /abyss quick <職業> <武器>} を送るだけなので、検証はサーバー側のコマンドが行う。
 */
public class LoadoutScreen extends Screen {
    private static final GameData.HeroClass[] CLASSES = GameData.HeroClass.values();
    private static final GameData.WeaponStyle[] WEAPONS = GameData.WeaponStyle.values();

    private static final int PW = 360;
    private static final int ROW = 18;
    private static final int CW = 110;
    private static final int WW = 74;
    private static final int WCOLS = 3;

    /** 前回の選択を覚えておく (開き直しても同じ組み合わせから始められるように) */
    private static int cls;
    private static int wpn;

    public LoadoutScreen() {
        super(Component.literal("出撃準備 — 職業と武器を選ぶ"));
    }

    private int x0() {
        return width / 2 - PW / 2;
    }

    private int y0() {
        return Math.max(4, height / 2 - panelH() / 2);
    }

    private int panelH() {
        return 24 + 12 + CLASSES.length * ROW + 52 + 26;
    }

    private int gridY() {
        return y0() + 24 + 12;
    }

    private int weaponX() {
        return x0() + 12 + CW + 12;
    }

    @Override
    protected void init() {
        int y = gridY();
        for (int i = 0; i < CLASSES.length; i++) {
            final int idx = i;
            addRenderableWidget(UiButton.of(CLASSES[i].name, x0() + 12, y, CW, ROW - 3, UiKit.GOLD, () -> cls = idx));
            y += ROW;
        }
        for (int i = 0; i < WEAPONS.length; i++) {
            final int idx = i;
            int wx = weaponX() + (i % WCOLS) * (WW + 4);
            int wy = gridY() + (i / WCOLS) * ROW;
            addRenderableWidget(UiButton.of(WEAPONS[i].weaponName, wx, wy, WW, ROW - 3, UiKit.CYAN, () -> wpn = idx));
        }
        int by = y0() + panelH() - 24;
        addRenderableWidget(UiButton.of("この組み合わせで出撃", width / 2 - 80, by, 160, 18, UiKit.GREEN, () -> {
            var conn = Minecraft.getInstance().getConnection();
            if (conn != null) conn.sendCommand("abyss quick " + CLASSES[cls].id + " " + WEAPONS[wpn].id);
            onClose();
        }));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x0 = x0();
        int y0 = y0();
        int x1 = x0 + PW;
        int y1 = y0 + panelH();
        UiKit.panel(g, x0, y0, x1, y1, UiKit.GOLD);
        UiKit.titleBar(g, font, x0, x1, y0, title.getString(), UiKit.GOLD);
        UiKit.section(g, font, "職業", x0 + 12, gridY() - 12, UiKit.GOLD);
        UiKit.section(g, font, "武器", weaponX(), gridY() - 12, UiKit.CYAN);
        super.render(g, mouseX, mouseY, partialTick);
        // 選んでいるボタンを枠で示す
        g.renderOutline(x0 + 11, gridY() + cls * ROW - 1, CW + 2, ROW - 1, 0xFFFFD23C);
        g.renderOutline(weaponX() + (wpn % WCOLS) * (WW + 4) - 1, gridY() + (wpn / WCOLS) * ROW - 1,
                WW + 2, ROW - 1, 0xFF7CE8FF);
        renderInfo(g, x0 + 12, gridY() + CLASSES.length * ROW + 4);
        UiKit.keyHints(g, font, width / 2, Math.min(height - 13, y1 + 5), "ESC", "閉じる");
    }

    /** 選んだ職業の能力と、武器の奥義の説明 */
    private void renderInfo(GuiGraphics g, int x, int y) {
        var c = CLASSES[cls];
        var w = WEAPONS[wpn];
        g.drawString(font, "§6" + c.name + " §7「" + c.title + "」 必殺技 §f" + c.skillName(), x, y, UiKit.TEXT, false);
        g.drawString(font, String.format("§7HP §f%.0f  §7攻撃 §f%.0f  §7攻速 §f%.2f  §7会心 §f%.0f%%  §7弾数 §f%d",
                c.baseHp, c.baseDamage, c.attackSpeed, c.crit * 100, c.projectiles), x, y + 11, UiKit.TEXT, false);
        g.drawString(font, "§b" + w.weaponName + " §7奥義「§f" + w.artName + "§7」 " + w.artDesc, x, y + 24, UiKit.TEXT, false);
        g.drawString(font, "§8出撃すると進行中の冒険は終わり、選んだ武器が 1 本配られます", x, y + 36, UiKit.MUTED, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
