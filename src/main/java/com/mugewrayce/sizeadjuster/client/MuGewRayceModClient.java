package com.mugewrayce.sizeadjuster.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.clientbridge.ScreenOpener;
import com.mugewrayce.sizeadjuster.clientbridge.ScreenOpenerHolder;
import com.mugewrayce.sizeadjuster.magic.MagicParticles;
import com.mugewrayce.sizeadjuster.client.particle.MagicParticleProvider;
import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import com.mugewrayce.sizeadjuster.component.MagicBookData;
import com.mugewrayce.sizeadjuster.component.ModComponents;
import com.mugewrayce.sizeadjuster.client.gui.EquipoiseStaffScreen;
import com.mugewrayce.sizeadjuster.client.gui.LifeMigrationScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicAggregationTableScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicAttachmentTableScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicBookExclusionScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicBookScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicBookTeleportScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicCrystalScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicStaffScreen;
import com.mugewrayce.sizeadjuster.client.gui.MagicStudyLecternScreen;
import com.mugewrayce.sizeadjuster.client.gui.ManaDetectorSettingsScreen;
import com.mugewrayce.sizeadjuster.client.gui.ProficiencyScreen;
import com.mugewrayce.sizeadjuster.client.gui.CrystalTableScreen;
import com.mugewrayce.sizeadjuster.client.gui.StudyCertScreen;
import com.mugewrayce.sizeadjuster.container.BaishanBagMenu;
import com.mugewrayce.sizeadjuster.container.CrystalTableMenu;
import com.mugewrayce.sizeadjuster.container.MagicAggregationTableMenu;
import com.mugewrayce.sizeadjuster.container.MagicAttachmentTableMenu;
import com.mugewrayce.sizeadjuster.container.MagicStudyLecternMenu;
import com.mugewrayce.sizeadjuster.entity.ModEntities;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.item.ModItems;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorResultPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorZoneRequestPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorZoneResultPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorSettingsPayload;
import com.mugewrayce.sizeadjuster.payload.ProficiencySnapshotPayload;
import com.mugewrayce.sizeadjuster.payload.RoleStatusPayload;
import com.mugewrayce.sizeadjuster.payload.SizeStatusPayload;
import com.mugewrayce.sizeadjuster.switchitem.EquipoiseSwitchMatrix;
import com.mugewrayce.sizeadjuster.switchitem.EquipoiseSwitchPayload;
import com.mugewrayce.sizeadjuster.switchitem.SwitchItems;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.core.WritableRegistry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * 客户端入口。
 *
 * <p>净化系切换改为 4 个方向键（默认 ↑↓←→，可在控制设置中修改），
 * 客户端只发送方向意图，由服务端按当前主手重算目标；旧的 i 键切换 GUI 已删除。</p>
 *
 * <p>{@code key.mugewrayce.settings}（i 键）在 W12 注册：按主手物品打开
 * 净化法杖 / 普通魔法杖 / 魔法水晶 / 魔法书设置界面；副手不触发。</p>
 */
public class MuGewRayceModClient implements ClientModInitializer {

    /** 方向键：下标与 {@link EquipoiseSwitchMatrix} 的方向码一致（0=↑、1=↓、2=←、3=→）。 */
    private static final KeyMapping[] SWITCH_KEYS = new KeyMapping[EquipoiseSwitchMatrix.DIRECTION_COUNT];

    /** 综合设置按键（i，W12）。 */
    private static KeyMapping settingsKey;

    /** W26：富集区探测序号，自增后随请求发往服务端并原样回填。 */
    private static int zoneSeq;

    @Override
    public void onInitializeClient() {
        // 公共物品类 → 客户端 GUI 的桥接实现（W01 4.2；服务端/未初始化时为空实现）
        ScreenOpenerHolder.set(new ScreenOpener() {
            @Override
            public void openBookOfLing() {
                Minecraft.getInstance().gui.setScreen(new BookOfLingScreen());
            }

            @Override
            public void openModBooklet() {
                // 独立“模组介绍册”物品：右键直接打开三栏 GUI，不经过柃之册一级界面。
                // parent 传 null，关闭 / ESC 直接回到游戏。
                Minecraft.getInstance().gui.setScreen(new BookletScreen());
            }

            @Override
            public void openRoleSwitch() {
                Minecraft.getInstance().gui.setScreen(new RoleSwitchScreen());
            }

            @Override
            public void openEquipoiseStaffSettings() {
                Minecraft.getInstance().gui.setScreen(new EquipoiseStaffScreen());
            }

            @Override
            public void openMagicStaffSettings() {
                Minecraft.getInstance().gui.setScreen(new MagicStaffScreen());
            }

            @Override
            public void openCrystalSettings() {
                Minecraft.getInstance().gui.setScreen(new MagicCrystalScreen());
            }

            @Override
            public void openMagicBook() {
                Minecraft.getInstance().gui.setScreen(new MagicBookScreen());
            }

            @Override
            public void openMagicBookTeleport() {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft.player == null) {
                    return;
                }
                MagicBookData data = minecraft.player.getMainHandItem()
                        .getOrDefault(ModComponents.MAGIC_BOOK_DATA, MagicBookData.DEFAULT);
                minecraft.gui.setScreen(new MagicBookTeleportScreen(null, data));
            }

            @Override
            public void openMagicBookExclusion() {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft.player == null) {
                    return;
                }
                MagicBookData data = minecraft.player.getMainHandItem()
                        .getOrDefault(ModComponents.MAGIC_BOOK_DATA, MagicBookData.DEFAULT);
                minecraft.gui.setScreen(new MagicBookExclusionScreen(null, data));
            }

            @Override
            public void openStudyCert() {
                Minecraft.getInstance().gui.setScreen(new StudyCertScreen());
            }

            @Override
            public void openManaDetectorSettings() {
                Minecraft.getInstance().gui.setScreen(new ManaDetectorSettingsScreen());
            }

            @Override
            public void requestManaDetectorZoneScan() {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft.player == null) {
                    return;
                }
                if (!ManaDetectorSettings.zoneEnabled()) {
                    minecraft.player.sendOverlayMessage(
                            Component.translatable("message.mugewrayce-mod.mana_detector.zone_disabled"));
                    return;
                }
                // W26：每次右键都是独立的新探测 —— 先清旧符号，只认这一次的回包
                int seq = ++zoneSeq;
                ManaDetectorHud.beginZoneScan(seq);
                ClientPlayNetworking.send(new ManaDetectorZoneRequestPayload(
                        seq, ManaDetectorSettings.highOnly()));
            }

            @Override
            public void openLifeMigration() {
                Minecraft.getInstance().gui.setScreen(new LifeMigrationScreen());
            }
        });

        // 4 个方向键：↑ 法杖、↓ 圣剑、← 圣弓、→ 归零
        KeyMapping.Category category = new KeyMapping.Category(
                Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "mugewrayce"));
        SWITCH_KEYS[EquipoiseSwitchMatrix.DIR_UP] =
                registerSwitchKey("key.mugewrayce.switch_staff", InputConstants.KEY_UP, category);
        SWITCH_KEYS[EquipoiseSwitchMatrix.DIR_DOWN] =
                registerSwitchKey("key.mugewrayce.switch_holy_sword", InputConstants.KEY_DOWN, category);
        SWITCH_KEYS[EquipoiseSwitchMatrix.DIR_LEFT] =
                registerSwitchKey("key.mugewrayce.switch_holy_bow", InputConstants.KEY_LEFT, category);
        SWITCH_KEYS[EquipoiseSwitchMatrix.DIR_RIGHT] =
                registerSwitchKey("key.mugewrayce.switch_zero_reset", InputConstants.KEY_RIGHT, category);

        // W12 综合设置按键（i）：按主手物品分发
        settingsKey = registerSwitchKey("key.mugewrayce.settings", InputConstants.KEY_I, category);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            for (int direction = 0; direction < SWITCH_KEYS.length; direction++) {
                while (SWITCH_KEYS[direction].consumeClick()) {
                    if (client.player != null && SwitchItems.isSwitchable(client.player.getMainHandItem())) {
                        ClientPlayNetworking.send(new EquipoiseSwitchPayload(direction));
                    }
                }
            }

            // i 键：只按主手分发；副手不触发；已有界面时只清空点击，不叠加打开
            while (settingsKey.consumeClick()) {
                if (client.player == null || client.gui.screen() != null) {
                    continue;
                }
                ItemStack held = client.player.getMainHandItem();
                if (held.getItem() == ModItems.equipoiseStaff) {
                    ScreenOpenerHolder.openEquipoiseStaffSettings();
                } else if (held.getItem() == MagicItems.magicStaff) {
                    ScreenOpenerHolder.openMagicStaffSettings();
                } else if (held.getItem() == MagicItems.magicCrystal) {
                    ScreenOpenerHolder.openCrystalSettings();
                } else if (held.getItem() == MagicItems.magicBook) {
                    ScreenOpenerHolder.openMagicBook();
                } else if (held.getItem() == MagicItems.manaDetector) {
                    // W25：主手探测器按 I 打开探测器设置
                    ScreenOpenerHolder.openManaDetectorSettings();
                }
            }
        });

        // 断开连接时重置客户端静态 GUI 状态（W01 4.4，避免跨世界/跨服务器残留）
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            RoleSwitchScreen.resetClientState();
            EquipoiseStaffScreen.resetClientState();
            ManaDetectorHud.reset();
            ManaDetectorSettings.reset();
            com.mugewrayce.sizeadjuster.client.ExamHudRenderer.reset();
        });

        // 被附加书附加过的武器：面板只显示 ×1/×2/×3 倍率（W14a）
        AttachmentTooltip.register();

        // W14c 灰度粒子：代码染色（点式 / 线式）
        ParticleProviderRegistry.getInstance().register(
                MagicParticles.MAGIC_POINT, MagicParticleProvider::new);
        ParticleProviderRegistry.getInstance().register(
                MagicParticles.MAGIC_LINE, MagicParticleProvider::new);

        // 净化魔法球 / 净化法阵 / 净化魔法阵（法杖施法）渲染器
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,
                ModEntities.EQUIPOISE_ORB, EquipoiseOrbRenderer::new);
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,
                ModEntities.MAGIC_BOLT, MagicBoltRenderer::new);
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,
                ModEntities.EQUIPOISE_CIRCLE, EquipoiseCircleRenderer::new);
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,
                ModEntities.EQUIPOISE_FORMATION, EquipoiseFormationRenderer::new);

        // 两种魔法体共用玩家模型渲染器（贴图 ls\19.png）
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,
                ModEntities.LIFELESS_MAGIC_BODY, MagicBodyRenderer::new);
        EntityRenderers.register(BuiltInClientRegistries.ENTITY_RENDERER,
                ModEntities.TRIAL_MAGIC_BODY, MagicBodyRenderer::new);

        // 柃之册尺寸 GUI：接收服务端回发的当前属性状态（更新已打开的尺寸 GUI 左侧面板）
        ClientPlayNetworking.registerGlobalReceiver(SizeStatusPayload.TYPE, (payload, context) ->
                context.client().execute(() -> {
                    if (Minecraft.getInstance().gui.screen() instanceof SizeAdjustScreen sizeScreen) {
                        sizeScreen.setStatus(payload.lines());
                    }
                }));

        // 角色切换 GUI：接收服务端回发的当前角色编号（刷新已打开的角色切换 / 迁移石 GUI）
        ClientPlayNetworking.registerGlobalReceiver(RoleStatusPayload.TYPE, (payload, context) ->
                context.client().execute(() -> {
                    RoleSwitchScreen.onRoleStatus(payload.role());
                    if (Minecraft.getInstance().gui.screen() instanceof LifeMigrationScreen migrationScreen) {
                        migrationScreen.onRoleStatus(payload.role());
                    }
                }));

        // W25：感知水晶 → 玩家魔法熟练度界面（S2C 快照，客户端只读）
        ClientPlayNetworking.registerGlobalReceiver(ProficiencySnapshotPayload.TYPE, (payload, context) ->
                context.client().execute(() ->
                        Minecraft.getInstance().gui.setScreen(new ProficiencyScreen(payload))));

        // W36：探测器三项状态由当前存档同步；设置界面改动也以服务端回写为准
        ClientPlayNetworking.registerGlobalReceiver(ManaDetectorSettingsPayload.TYPE, (payload, context) ->
                context.client().execute(() ->
                        ManaDetectorSettings.apply(
                                payload.hud(), payload.zone(), payload.highOnly())));

        // 魔力值探测器 HUD（W24）：主手 / 副手手持时在物品栏上方显示 5×5，每秒即时刷新
        ManaDetectorHud.register();
        ClientPlayNetworking.registerGlobalReceiver(ManaDetectorResultPayload.TYPE, (payload, context) ->
                context.client().execute(() -> ManaDetectorHud.accept(payload.values())));
        // W25：富集区探测回包（找到 → HUD 中心指向；没找到 → HUD 红色 X + 准星下方限时文字）
        // W26：只采用最后一次请求的回包；过期回包不画符号、也不弹提示
        ClientPlayNetworking.registerGlobalReceiver(ManaDetectorZoneResultPayload.TYPE, (payload, context) ->
                context.client().execute(() ->
                        ManaDetectorHud.acceptZone(
                                payload.seq(), payload.found(), payload.x(), payload.y(), payload.z())));

        // W15：考试 HUD（屏幕两行；只有发起者会收到包）
        com.mugewrayce.sizeadjuster.client.ExamHudRenderer.register();
        ClientPlayNetworking.registerGlobalReceiver(
                com.mugewrayce.sizeadjuster.payload.ExamHudPayload.TYPE, (payload, context) ->
                        context.client().execute(() ->
                                com.mugewrayce.sizeadjuster.client.ExamHudRenderer.accept(payload)));

        // 百杉包 GUI（依赖 fabric-menu-api-v1 的 classtweaker 使 register/ScreenConstructor 公开）
        MenuScreens.register((WritableRegistry<MenuScreens.ScreenConstructor<?, ?>>) BuiltInClientRegistries.MENU_SCREEN,
                BaishanBagMenu.TYPE,
                (MenuScreens.ScreenConstructor<BaishanBagMenu, BagScreen>) (menu, inventory, title) ->
                        new BagScreen(menu, inventory, title));

        // W10：聚合台 GUI
        MenuScreens.register((WritableRegistry<MenuScreens.ScreenConstructor<?, ?>>) BuiltInClientRegistries.MENU_SCREEN,
                MagicAggregationTableMenu.TYPE,
                (MenuScreens.ScreenConstructor<MagicAggregationTableMenu, MagicAggregationTableScreen>)
                        (menu, inventory, title) -> new MagicAggregationTableScreen(menu, inventory, title));

        // W10：附加台 GUI
        MenuScreens.register((WritableRegistry<MenuScreens.ScreenConstructor<?, ?>>) BuiltInClientRegistries.MENU_SCREEN,
                MagicAttachmentTableMenu.TYPE,
                (MenuScreens.ScreenConstructor<MagicAttachmentTableMenu, MagicAttachmentTableScreen>)
                        (menu, inventory, title) -> new MagicAttachmentTableScreen(menu, inventory, title));

        // W11：魔法学习讲台 GUI
        MenuScreens.register((WritableRegistry<MenuScreens.ScreenConstructor<?, ?>>) BuiltInClientRegistries.MENU_SCREEN,
                MagicStudyLecternMenu.TYPE,
                (MenuScreens.ScreenConstructor<MagicStudyLecternMenu, MagicStudyLecternScreen>)
                        (menu, inventory, title) -> new MagicStudyLecternScreen(menu, inventory, title));

        // W20：水晶拆合台 GUI
        MenuScreens.register((WritableRegistry<MenuScreens.ScreenConstructor<?, ?>>) BuiltInClientRegistries.MENU_SCREEN,
                CrystalTableMenu.TYPE,
                (MenuScreens.ScreenConstructor<CrystalTableMenu, CrystalTableScreen>)
                        (menu, inventory, title) -> new CrystalTableScreen(menu, inventory, title));

        // W16：高级魔法学习讲台 GUI（同一屏幕，高级皮肤）
        MenuScreens.register((WritableRegistry<MenuScreens.ScreenConstructor<?, ?>>) BuiltInClientRegistries.MENU_SCREEN,
                MagicStudyLecternMenu.ADVANCED_TYPE,
                (MenuScreens.ScreenConstructor<MagicStudyLecternMenu, MagicStudyLecternScreen>)
                        (menu, inventory, title) -> new MagicStudyLecternScreen(menu, inventory, title,
                                MagicStudyLecternScreen.LecternSkin.ADVANCED));

        // 预注册 GUI 贴图：客户端完全启动后同步加载
        // （注意：onInitializeClient 在 Minecraft.<init> 期间执行，getTextureManager() 尚为 null）
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            registerGuiTexture(client, BagScreen.TEXTURE);
            registerGuiTexture(client, MagicAggregationTableScreen.BACKGROUND);
            registerGuiTexture(client, MagicAggregationTableScreen.OPTION_NORMAL);
            registerGuiTexture(client, MagicAggregationTableScreen.OPTION_PRESSED);
            registerGuiTexture(client, MagicAggregationTableScreen.CRAFT_NORMAL);
            registerGuiTexture(client, MagicAggregationTableScreen.CRAFT_PRESSED);
            registerGuiTexture(client, MagicAttachmentTableScreen.BACKGROUND);
            registerGuiTexture(client, MagicAttachmentTableScreen.BUTTON_NORMAL);
            registerGuiTexture(client, MagicAttachmentTableScreen.BUTTON_PRESSED);
            registerGuiTexture(client, MagicStudyLecternScreen.BACKGROUND);
            registerGuiTexture(client, MagicStudyLecternScreen.BIG_NORMAL);
            registerGuiTexture(client, MagicStudyLecternScreen.BIG_PRESSED);
            registerGuiTexture(client, MagicStudyLecternScreen.BIG_DISABLED);
            registerGuiTexture(client, MagicStudyLecternScreen.MID_NORMAL);
            registerGuiTexture(client, MagicStudyLecternScreen.MID_PRESSED);
            registerGuiTexture(client, MagicStudyLecternScreen.MID_DISABLED);
            registerGuiTexture(client, MagicStudyLecternScreen.SMALL_NORMAL);
            registerGuiTexture(client, MagicStudyLecternScreen.SMALL_PRESSED);
            registerGuiTexture(client, MagicStudyLecternScreen.SMALL_DISABLED);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_BACKGROUND);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_BIG_NORMAL);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_BIG_PRESSED);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_BIG_DISABLED);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_MID_NORMAL);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_MID_PRESSED);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_MID_DISABLED);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_SMALL_NORMAL);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_SMALL_PRESSED);
            registerGuiTexture(client, MagicStudyLecternScreen.ADVANCED_SMALL_DISABLED);
            // W20：水晶拆合台（背景 + 两个按键态）
            registerGuiTexture(client, CrystalTableScreen.BACKGROUND);
            registerGuiTexture(client, CrystalTableScreen.BUTTON_NORMAL);
            registerGuiTexture(client, CrystalTableScreen.BUTTON_PRESSED);
        });
    }

    private static void registerGuiTexture(Minecraft client, Identifier texture) {
        client.getTextureManager().registerProvider(texture, TextureProvider2d.INSTANCE);
        client.getTextureManager().getTexture(texture);
    }

    private static KeyMapping registerSwitchKey(String translationKey, int defaultKey, KeyMapping.Category category) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping(translationKey, defaultKey, category));
    }
}
