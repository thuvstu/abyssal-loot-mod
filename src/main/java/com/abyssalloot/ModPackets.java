package com.abyssalloot;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * クライアントキー・GUI -> サーバーの操作パケット
 *  (act: art/skill/dash/hub/next, forge, shop, compare, attr, boon, floor_event)
 * と、サーバー→クライアントの同期パケット (HudSync / CompareSync / StatusSync / HubSync /
 *  BoonSync / FloorEventSync)。
 */
public final class ModPackets {
    /**
     * クライアントへ送る (相手が MOD のチャンネルを持たない接続なら送らない).
     * MOD 未導入のクライアントやテスト用の仮想プレイヤーへの送信で例外になるのを防ぐ.
     */
    public static void send(ServerPlayer player, CustomPacketPayload payload) {
        if (player.connection == null || !player.connection.hasChannel(payload)) return;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, payload);
    }

    private ModPackets() {}

    /** 鍛造画面の合成ボタン (中身なし。開いているメニューのスロットで合成) */
    public record ForgePacket() implements CustomPacketPayload {
        public static final Type<ForgePacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "forge"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ForgePacket> CODEC = StreamCodec.of(
                (buf, p) -> {},
                buf -> new ForgePacket());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー→クライアント: ノクターンの数列入力モードの開始/終了 (数字キー・持ち替えの横取りに使う) */
    public record NocturneSync(boolean input) implements CustomPacketPayload {
        public static final Type<NocturneSync> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "nocturne"));
        public static final StreamCodec<RegistryFriendlyByteBuf, NocturneSync> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeBoolean(p.input()),
                buf -> new NocturneSync(buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(NocturneSync payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientKeys.setNocturneInput(payload.input()));
        }
    }

    public record ActPacket(String kind) implements CustomPacketPayload {
        public static final Type<ActPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "act"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ActPacket> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeUtf(p.kind(), 16),
                buf -> new ActPacket(buf.readUtf(16)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var reg = event.registrar("1");
        reg.playToServer(ActPacket.TYPE, ActPacket.CODEC, ModPackets::handle);
        reg.playToClient(HudSync.TYPE, HudSync.CODEC, HudSync::handle);
        reg.playToServer(ForgePacket.TYPE, ForgePacket.CODEC, ModPackets::handleForge);
        reg.playToServer(ShopPacket.TYPE, ShopPacket.CODEC, ModPackets::handleShop);
        reg.playToServer(VaultPacket.TYPE, VaultPacket.CODEC, ModPackets::handleVault);
        reg.playToServer(GachaPacket.TYPE, GachaPacket.CODEC, ModPackets::handleGacha);
        reg.playToClient(GachaResult.TYPE, GachaResult.CODEC, GachaResult::handle);
        reg.playToServer(WorkshopPacket.TYPE, WorkshopPacket.CODEC, ModPackets::handleWorkshop);
        reg.playToClient(OpenScreen.TYPE, OpenScreen.CODEC, OpenScreen::handle);
        reg.playToServer(ComparePacket.TYPE, ComparePacket.CODEC, ModPackets::handleCompare);
        reg.playToClient(CompareSync.TYPE, CompareSync.CODEC, CompareSync::handle);
        reg.playToClient(StatusSync.TYPE, StatusSync.CODEC, StatusSync::handle);
        reg.playToServer(AttrPacket.TYPE, AttrPacket.CODEC, ModPackets::handleAttr);
        reg.playToClient(HubSync.TYPE, HubSync.CODEC, HubSync::handle);
        reg.playToClient(BoonSync.TYPE, BoonSync.CODEC, BoonSync::handle);
        reg.playToServer(BoonPacket.TYPE, BoonPacket.CODEC, ModPackets::handleBoon);
        reg.playToClient(FloorEventSync.TYPE, FloorEventSync.CODEC, FloorEventSync::handle);
        reg.playToServer(FloorEventPacket.TYPE, FloorEventPacket.CODEC, ModPackets::handleFloorEvent);
        reg.playToClient(NocturneSync.TYPE, NocturneSync.CODEC, NocturneSync::handle);
    }

    /** 商店GUIの購入ボタン (1-3) */
    public record ShopPacket(int index) implements CustomPacketPayload {
        public static final Type<ShopPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "shop"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ShopPacket> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeVarInt(p.index()),
                buf -> new ShopPacket(buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 保管庫の操作 (Vault.Menu#act: 0=区分 1=ページ送り 2=一括収納 3=整列 4=消耗品も一括収納) */
    public record VaultPacket(int action, int arg) implements CustomPacketPayload {
        public static final Type<VaultPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "vault"));
        public static final StreamCodec<RegistryFriendlyByteBuf, VaultPacket> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.action());
                    buf.writeVarInt(p.arg());
                },
                buf -> new VaultPacket(buf.readVarInt(), buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }


    /** ガチャを引く (n = 1 / 10) */
    public record GachaPacket(int n) implements CustomPacketPayload {
        public static final Type<GachaPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "gacha"));
        public static final StreamCodec<RegistryFriendlyByteBuf, GachaPacket> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeVarInt(p.n()), buf -> new GachaPacket(buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** ガチャの結果 (空なら画面を開くだけ)。pityLeft = 神話確定まで / shards = 残りの欠片 */
    public record GachaResult(java.util.List<net.minecraft.world.item.ItemStack> items, int pityLeft, int shards,
                              boolean free) implements CustomPacketPayload {
        public static final Type<GachaResult> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "gacha_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, GachaResult> CODEC = StreamCodec.of(
                (buf, p) -> {
                    net.minecraft.world.item.ItemStack.OPTIONAL_LIST_STREAM_CODEC.encode(buf, p.items());
                    buf.writeVarInt(p.pityLeft());
                    buf.writeVarInt(p.shards());
                    buf.writeBoolean(p.free());
                },
                buf -> new GachaResult(net.minecraft.world.item.ItemStack.OPTIONAL_LIST_STREAM_CODEC.decode(buf),
                        buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(GachaResult payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientGui.openGacha(payload));
        }
    }

    /** 装備工房 (クリエイティブ) で作る装備の仕様 */
    public record WorkshopPacket(boolean weapon, String style, String piece, String set, String rarity, String trait,
                                 String skill, int forge, java.util.List<String> keys, java.util.List<Double> values,
                                 String name) implements CustomPacketPayload {
        public static final Type<WorkshopPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "workshop"));
        public static final StreamCodec<RegistryFriendlyByteBuf, WorkshopPacket> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeBoolean(p.weapon());
                    for (String s : new String[]{p.style(), p.piece(), p.set(), p.rarity(), p.trait(), p.skill(), p.name()}) {
                        buf.writeUtf(s == null ? "" : s, 64);
                    }
                    buf.writeVarInt(p.forge());
                    buf.writeVarInt(p.keys().size());
                    for (int i = 0; i < p.keys().size(); i++) {
                        buf.writeUtf(p.keys().get(i), 32);
                        buf.writeDouble(p.values().get(i));
                    }
                },
                buf -> {
                    boolean w = buf.readBoolean();
                    String[] s = new String[7];
                    for (int i = 0; i < 7; i++) s[i] = buf.readUtf(64);
                    int forge = buf.readVarInt();
                    int n = Math.min(8, buf.readVarInt());
                    var keys = new java.util.ArrayList<String>();
                    var vals = new java.util.ArrayList<Double>();
                    for (int i = 0; i < n; i++) {
                        keys.add(buf.readUtf(32));
                        vals.add(buf.readDouble());
                    }
                    return new WorkshopPacket(w, s[0], s[1], s[2], s[3], s[4], s[5], forge, keys, vals, s[6]);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバーからクライアントの画面を開かせる (id = workshop) */
    public record OpenScreen(String id) implements CustomPacketPayload {
        public static final Type<OpenScreen> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "open_screen"));
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenScreen> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeUtf(p.id(), 32), buf -> new OpenScreen(buf.readUtf(32)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(OpenScreen payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientGui.openScreen(payload.id()));
        }
    }

    /** 装備比較GUIの「比較する」ボタン (中身なし。開いているメニューのスロットで計算) */
    public record ComparePacket() implements CustomPacketPayload {
        public static final Type<ComparePacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "compare"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ComparePacket> CODEC = StreamCodec.of(
                (buf, p) -> {},
                buf -> new ComparePacket());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void writeLines(RegistryFriendlyByteBuf buf, java.util.List<String> lines) {
        buf.writeVarInt(lines.size());
        for (String s : lines) buf.writeUtf(s, 512);
    }

    private static java.util.List<String> readLines(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        var out = new java.util.ArrayList<String>(n);
        for (int i = 0; i < n; i++) out.add(buf.readUtf(512));
        return out;
    }

    /** サーバー→クライアント: 装備比較の結果テキスト (A側/B側) */
    public record CompareSync(java.util.List<String> left, java.util.List<String> right)
            implements CustomPacketPayload {
        public static final Type<CompareSync> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "compare_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CompareSync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    writeLines(buf, p.left());
                    writeLines(buf, p.right());
                },
                buf -> new CompareSync(readLines(buf), readLines(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(CompareSync payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientGui.showCompare(payload.left(), payload.right()));
        }
    }

    /** サーバー→クライアント: ステータス画面の表示テキスト */
    public record StatusSync(java.util.List<String> lines) implements CustomPacketPayload {
        public static final Type<StatusSync> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "status"));
        public static final StreamCodec<RegistryFriendlyByteBuf, StatusSync> CODEC = StreamCodec.of(
                (buf, p) -> writeLines(buf, p.lines()),
                buf -> new StatusSync(readLines(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(StatusSync payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientGui.showStatus(payload.lines()));
        }
    }

    /** ステータスGUIの属性ボタン (0-9) */
    public record AttrPacket(int index) implements CustomPacketPayload {
        public static final Type<AttrPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "attr"));
        public static final StreamCodec<RegistryFriendlyByteBuf, AttrPacket> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeVarInt(p.index()),
                buf -> new AttrPacket(buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** 祝福選択GUIの決定ボタン (祝福ID) */
    public record BoonPacket(String id) implements CustomPacketPayload {
        public static final Type<BoonPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "boon_choose"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BoonPacket> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeUtf(p.id(), 64),
                buf -> new BoonPacket(buf.readUtf(64)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * サーバー→クライアント: 汎用選択画面 (層間イベント・遺物・技能) を開く.
     * mode: event (層間イベント4択) / relic (遺物3択) / passive (技能3択).
     * names・descs は表示用、footer は画面下部の補足、portalOpen で「次の層へ」ボタンを出す.
     */
    public record FloorEventSync(String mode, String title, java.util.List<String> ids,
                                 java.util.List<String> names, java.util.List<String> descs,
                                 String footer, boolean portalOpen) implements CustomPacketPayload {
        public static final Type<FloorEventSync> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "floor_event_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, FloorEventSync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUtf(p.mode(), 16);
                    buf.writeUtf(p.title(), 256);
                    writeLines(buf, p.ids());
                    writeLines(buf, p.names());
                    writeLines(buf, p.descs());
                    buf.writeUtf(p.footer(), 256);
                    buf.writeBoolean(p.portalOpen());
                },
                buf -> new FloorEventSync(buf.readUtf(16), buf.readUtf(256), readLines(buf),
                        readLines(buf), readLines(buf), buf.readUtf(256), buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(FloorEventSync payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientGui.showFloorEvent(payload.mode(), payload.title(),
                    payload.ids(), payload.names(), payload.descs(), payload.footer(), payload.portalOpen()));
        }
    }

    /** 汎用選択画面の決定 (mode + id)。サーバー側で提示中かを再検証する */
    public record FloorEventPacket(String mode, String id) implements CustomPacketPayload {
        public static final Type<FloorEventPacket> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "floor_event_choose"));
        public static final StreamCodec<RegistryFriendlyByteBuf, FloorEventPacket> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUtf(p.mode(), 16);
                    buf.writeUtf(p.id(), 64);
                },
                buf -> new FloorEventPacket(buf.readUtf(16), buf.readUtf(64)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** サーバー→クライアント: 祝福の3択表示 (選択GUIを開く)。remaining = 未選択の残数 */
    /** owned = 今の冒険で持っている祝福 ("id:個数")。選ぶ前に重ね取りかどうか分かるように */
    public record BoonSync(java.util.List<String> choices, int remaining, java.util.List<String> owned)
            implements CustomPacketPayload {
        public static final Type<BoonSync> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "boon_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BoonSync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    writeLines(buf, p.choices());
                    buf.writeVarInt(p.remaining());
                    writeLines(buf, p.owned());
                },
                buf -> new BoonSync(readLines(buf), buf.readVarInt(), readLines(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(BoonSync payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientGui.showBoonChoices(payload.choices(), payload.remaining(), payload.owned()));
        }
    }

    /** サーバー→クライアント: 操作ハブを開く (進行状況を同梱) */
    public record HubSync(boolean inRun, int floor, int kills, int waveTotal, int floorKills,
                          float soul, int pendingBoons, int portalOpen, String mode)
            implements CustomPacketPayload {
        public static final Type<HubSync> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "hub"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HubSync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeBoolean(p.inRun());
                    buf.writeVarInt(p.floor());
                    buf.writeVarInt(p.kills());
                    buf.writeVarInt(p.waveTotal());
                    buf.writeVarInt(p.floorKills());
                    buf.writeFloat(p.soul());
                    buf.writeVarInt(p.pendingBoons());
                    buf.writeVarInt(p.portalOpen());
                    buf.writeUtf(p.mode(), 16);
                },
                buf -> new HubSync(buf.readBoolean(), buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readVarInt(), buf.readFloat(),
                        buf.readVarInt(), buf.readVarInt(), buf.readUtf(16)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(HubSync payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientGui.openHub(payload));
        }
    }

    /** サーバー→クライアント: HUD表示用ステータス (1秒ごと。CT中は0.1秒ごと) */
    public record HudSync(float soul, int floor, int level, int kills, int combo,
                          int attrPoints, int portalOpen, int pendingBoons,
                          float lightCd, float skillCd,
                          int relicPending, int passivePending,
                          String subSkill, float subCd,
                          int waveTotal, int floorKills, float hp, float maxHp,
                          boolean inRun)
            implements CustomPacketPayload {
        public static final Type<HudSync> TYPE =
                new Type<>(Identifier.fromNamespaceAndPath(AbyssalLootMod.MODID, "hud"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HudSync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeFloat(p.soul());
                    buf.writeVarInt(p.floor());
                    buf.writeVarInt(p.level());
                    buf.writeVarInt(p.kills());
                    buf.writeVarInt(p.combo());
                    buf.writeVarInt(p.attrPoints());
                    buf.writeVarInt(p.portalOpen());
                    buf.writeVarInt(p.pendingBoons());
                    buf.writeFloat(p.lightCd());
                    buf.writeFloat(p.skillCd());
                    buf.writeBoolean(p.relicPending() != 0);
                    buf.writeBoolean(p.passivePending() != 0);
                    buf.writeUtf(p.subSkill(), 32);
                    buf.writeFloat(p.subCd());
                    buf.writeVarInt(p.waveTotal());
                    buf.writeVarInt(p.floorKills());
                    buf.writeFloat(p.hp());
                    buf.writeFloat(p.maxHp());
                    buf.writeBoolean(p.inRun());
                },
                buf -> new HudSync(buf.readFloat(), buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readVarInt(),
                        buf.readFloat(), buf.readFloat(),
                        buf.readBoolean() ? 1 : 0, buf.readBoolean() ? 1 : 0,
                        buf.readUtf(32), buf.readFloat(),
                        buf.readVarInt(), buf.readVarInt(), buf.readFloat(), buf.readFloat(),
                        buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        /** クライアント側で受信 (ClientHudへ反映) */
        public static void handle(HudSync payload, IPayloadContext ctx) {
            ctx.enqueueWork(() -> ClientHud.update(payload));
        }
    }
    private static void handle(ActPacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) {
                switch (payload.kind()) {
                    case "art" -> SkillHandler.tryArt(sp);
                    case "skill" -> SkillHandler.trySkill(sp);
                    case "dash" -> SkillHandler.dash(sp);
                    case "hub" -> ModPackets.send(sp, RunManager.hubStatus(sp));
                    case "next" -> RunManager.tryNextFloor(sp);
                    case "sub" -> SkillHandler.trySubSkill(sp);
                    case "quick" -> Consumables.quickUse(sp);
                    case "vault" -> Vault.open(sp, 0);
                    case "noct_swing" -> Nocturne.onAirSwing(sp);
                    default -> {
                        // 数列入力の数字キー: noct_d0 .. noct_d9
                        String k = payload.kind();
                        if (k.length() == 7 && k.startsWith("noct_d") && Character.isDigit(k.charAt(6))) {
                            Nocturne.onDigit(sp, k.charAt(6) - '0');
                        } else {
                            AbyssalLootMod.LOGGER.warn("unknown act: " + k);
                        }
                    }
                }
            }
        });
    }

    private static void handleAttr(AttrPacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) {
                if (StatCalc.addAttrPoint(sp, payload.index())) {
                    ModPackets.send(sp,
                            new StatusSync(RunManager.statusLines(sp)));
                }
            }
        });
    }

    /** 祝福選択GUIの決定 (サーバー側で3択からの選択かを再検証) */
    private static void handleBoon(BoonPacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) {
                BoonHandler.chooseBoon(sp, payload.id());
            }
        });
    }

    /** 汎用選択画面 (層間イベント・遺物・技能) の決定。各処理が提示中かを再検証する */
    private static void handleFloorEvent(FloorEventPacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) {
                switch (payload.mode()) {
                    case "relic" -> FloorEvents.doRelic(sp, payload.id());
                    case "passive" -> FloorEvents.doPassive(sp, payload.id());
                    case "sub" -> SkillHandler.setSubSkill(sp, payload.id());
                    case "event" -> FloorEvents.doEvent(sp, payload.id());
                    default -> AbyssalLootMod.LOGGER.warn(
                            "unknown floor event mode: {} (id={})", payload.mode(), payload.id());
                }
            }
        });
    }

    private static void handleForge(ForgePacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp
                    && sp.containerMenu instanceof ForgeMenu fm) {
                FloorEvents.doMergeStacks(sp,
                        fm.getSlot(ForgeMenu.SLOT_WEAPON).getItem(),
                        fm.getSlot(ForgeMenu.SLOT_MATERIAL).getItem());
            }
        });
    }

    private static void handleShop(ShopPacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp
                    && sp.containerMenu instanceof ShopMenu sm) {
                boolean before = sp.getData(ModAttachments.EVENT_DONE.get()) != 0;
                FloorEvents.doBuy(sp, payload.index());
                // 購入成功 (イベント消費) したら売約済み表示に更新
                if (!before && sp.getData(ModAttachments.EVENT_DONE.get()) != 0) {
                    sm.markSold(payload.index());
                }
            }
        });
    }

    private static void handleGacha(GachaPacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp) Gacha.pull(sp, payload.n());
        });
    }

    /** 装備工房: クリエイティブ (または OP) のみ。仕様どおりの装備を手持ち (満杯なら保管庫) へ */
    private static void handleWorkshop(WorkshopPacket p, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer sp)) return;
            if (!sp.isCreative() && !sp.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) {
                sp.displayClientMessage(net.minecraft.network.chat.Component.literal("§c装備工房はクリエイティブ専用"), true);
                return;
            }
            var affixes = new java.util.LinkedHashMap<String, Double>();
            for (int i = 0; i < p.keys().size(); i++) affixes.put(p.keys().get(i), p.values().get(i));
            GameData.WeaponStyle style = null;
            net.minecraft.world.item.Item piece = null;
            if (p.weapon()) {
                for (var w : GameData.WeaponStyle.VALUES) if (w.id.equals(p.style())) style = w;
                if (style == null) return;
            } else {
                piece = switch (p.piece()) {
                    case "helm" -> ModItems.ABYSS_HELM.get();
                    case "legs" -> ModItems.ABYSS_LEGS.get();
                    case "boots" -> ModItems.ABYSS_BOOTS.get();
                    default -> ModItems.ABYSS_CHEST.get();
                };
            }
            var stack = GearFactory.makeCustom(style, piece, p.set().isEmpty() ? null : p.set(), p.rarity(),
                    p.trait().isEmpty() ? null : p.trait(), p.skill().isEmpty() ? null : p.skill(), p.forge(), affixes,
                    p.name());
            if (style != null) GearData.syncLook(stack);
            LootHandler.giveOrDrop(sp, stack);
            sp.displayClientMessage(net.minecraft.network.chat.Component.literal("§a作成: ").append(stack.getHoverName()), true);
        });
    }

    private static void handleVault(VaultPacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp && sp.containerMenu instanceof Vault.Menu vm) {
                vm.act(sp, payload.action(), payload.arg());
            }
        });
    }

    private static void handleCompare(ComparePacket payload, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer sp
                    && sp.containerMenu instanceof CompareMenu cm) {
                var left = GearData.compareLines(sp, cm.getSlot(CompareMenu.SLOT_A).getItem());
                var right = GearData.compareLines(sp, cm.getSlot(CompareMenu.SLOT_B).getItem());
                ModPackets.send(sp,
                        new CompareSync(left, right));
            }
        });
    }
}
