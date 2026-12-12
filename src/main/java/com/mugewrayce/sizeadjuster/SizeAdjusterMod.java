package com.mugewrayce.sizeadjuster;

import com.mugewrayce.sizeadjuster.command.SizeCommand;
import com.mugewrayce.sizeadjuster.data.CertCounter;
import com.mugewrayce.sizeadjuster.entity.IcefairShields;
import com.mugewrayce.sizeadjuster.entity.EquipoiseFormationEntity;
import com.mugewrayce.sizeadjuster.item.EquipoiseStaffItem;
import com.mugewrayce.sizeadjuster.magic.MagicDamage;
import com.mugewrayce.sizeadjuster.magic.MagicParticles;
import com.mugewrayce.sizeadjuster.magic.cast.FlashLightTracker;
import com.mugewrayce.sizeadjuster.magic.cast.StaffCaster;
import com.mugewrayce.sizeadjuster.magic.cast.TimePauseZone;
import com.mugewrayce.sizeadjuster.magic.mana.ManaLock;
import com.mugewrayce.sizeadjuster.magic.mana.ManaStorage;
import com.mugewrayce.sizeadjuster.magic.mana.ManaTicker;
import com.mugewrayce.sizeadjuster.payload.CrystalSettingsPayload;
import com.mugewrayce.sizeadjuster.payload.LifeMigrationPayload;
import com.mugewrayce.sizeadjuster.payload.MagicBookCastPayload;
import com.mugewrayce.sizeadjuster.payload.MagicBookSettingsPayload;
import com.mugewrayce.sizeadjuster.payload.MagicStaffSelectionPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorRequestPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorResultPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorZoneRequestPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorZoneResultPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorSettingsPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorSettingsUpdatePayload;
import com.mugewrayce.sizeadjuster.payload.ProficiencySnapshotPayload;
import com.mugewrayce.sizeadjuster.payload.RoleActionPayload;
import com.mugewrayce.sizeadjuster.payload.RoleStatusPayload;
import com.mugewrayce.sizeadjuster.payload.SizeActionPayload;
import com.mugewrayce.sizeadjuster.payload.SizeStatusPayload;
import com.mugewrayce.sizeadjuster.payload.StaffModePayload;
import com.mugewrayce.sizeadjuster.payload.StaffSyncPayload;
import com.mugewrayce.sizeadjuster.registry.ModRegistry;
import com.mugewrayce.sizeadjuster.switchitem.EquipoiseSwitchPayload;
import com.mugewrayce.sizeadjuster.util.PlayerRoles;
import com.mugewrayce.sizeadjuster.util.PlayerStateCleanup;
import com.mugewrayce.sizeadjuster.util.RoleStore;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SizeAdjusterMod implements ModInitializer {
    public static final String MOD_ID = "mugewrayce-mod";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("mugewrayce mod initializing for Minecraft 26.1...");

        ModRegistry.register();
        MagicParticles.register();
        // W20：水晶块的世界生成注入（configured/placed feature 走数据包，注入走 Fabric API）
        com.mugewrayce.sizeadjuster.worldgen.CrystalWorldgen.register();
        // W24：魔法书 / 附加书 / 生命迁移石注入原版结构奖励箱
        com.mugewrayce.sizeadjuster.loot.LootInjection.register();
        EquipoiseSwitchPayload.register();
        EquipoiseStaffItem.registerEvents();
        SizeActionPayload.register();
        SizeStatusPayload.register();
        StaffModePayload.register();
        MagicStaffSelectionPayload.register();
        StaffSyncPayload.register();
        CrystalSettingsPayload.register();
        MagicBookSettingsPayload.register();
        MagicBookCastPayload.register();
        LifeMigrationPayload.register();
        ManaDetectorRequestPayload.register();
        ManaDetectorResultPayload.register();
        ManaDetectorZoneRequestPayload.register();
        ManaDetectorZoneResultPayload.register();
        ProficiencySnapshotPayload.register();
        ManaDetectorSettingsPayload.register();
        ManaDetectorSettingsUpdatePayload.register();
        RoleActionPayload.register();
        RoleStatusPayload.register();
        // W15：考试 HUD 包（S2C）+ 考试总控（tick / 死亡 / 破坏 / 停服保存）
        com.mugewrayce.sizeadjuster.payload.ExamHudPayload.register();
        com.mugewrayce.sizeadjuster.magic.exam.ExamManager.register();

        // 伤害拦截（按玩家当前状态逐层判定）：
        // 1) 手动防御魔法阵（法杖·防御）：生效期间抵挡一切伤害（投射物由阵法实体反弹）；
        // 2) 特殊角色系统：
        //    - 强制处决/绝对死亡伤害（/kill、虚空）：任何情况下放行（可被 /kill 杀）；
        //    - 豁免伤害（火焰/冰冻/溺水/凋零效果）：排除在免疫范围之外，会生效（但非"攻击"，
        //      不触发 icefair 自动防御魔法阵）；
        //    - 魔法体（魔法体角色及一切特殊角色）：物理免疫——其余一切物理/环境伤害免疫
        //      （纯魔法体的远程投射物另由 mixin 直接穿过，见 mixin/MagicBodyPlayerProjectileMixin）；
        //    - icefair：受到"攻击"（近战/投射物等，DamageSource 带有直接攻击实体）命中时，
        //      优先执行自动防御魔法阵逻辑——在受伤方向召唤小的净化魔法防御阵并抵挡该方向伤害。
        //    触发来源包括：法杖/归零魔法球等魔法伤害、箭、三叉戟、雪球、鸡蛋、末影珍珠、
        //      烈焰弹/火球/小火球、凋灵之首、风弹、羊驼唾沫、潜影弹、监守者远程/近战、
        //      玩家及几乎所有生物（含蜜蜂、山羊）的近战、戳刺/冲锋等攻击。
        //    注意：ServerLivingEntityEvents.ALLOW_DAMAGE 语义为
        //      false=取消/抵挡伤害，true=允许伤害生效。
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof Player player) {
                // 手动防御魔法阵：像盾牌一样抵御一切伤害；
                // 统一规则 B-2：不能抵挡来自魔法阵的伤害（icefair 自动防御阵同样在
                // IcefairShields.onAttackDamage 里放行魔法阵伤害）。
                if (EquipoiseFormationEntity.isDefenseActive(player.getUUID())
                        && !EquipoiseFormationEntity.isFormationDamage(source)) {
                    return false;
                }
                int role = PlayerRoles.getRole(player);
                if (role != PlayerRoles.ROLE_DEFAULT) {
                    // 强制处决/绝对死亡（/kill、虚空）：放行（可被杀死）
                    if (PlayerRoles.isForcedKill(source)) {
                        return true;
                    }
                    // 豁免伤害（火焰/冰冻/溺水/凋零效果）：排除在免疫范围外，会生效，
                    // 但不触发自动防御魔法阵（非"攻击"，无攻击实体）
                    if (PlayerRoles.isExemptDamage(source)) {
                        return true;
                    }
                    // 魔法伤害（净化魔法球/归零魔法球、群体伤害魔法阵、W14 魔法体系等）
                    if (MagicDamage.is(source)) {
                        if (PlayerRoles.isIcefair(role)
                                && entity.level() instanceof ServerLevel serverLevel) {
                            return IcefairShields.onAttackDamage(serverLevel, player, source);
                        }
                        return true; // 纯魔法体：放行魔法伤害
                    }
                    // 其余非魔法伤害：icefair 受"攻击"（近战/投射物，带直接攻击实体）命中时触发自动防御
                    if (PlayerRoles.isIcefair(role)
                            && entity.level() instanceof ServerLevel serverLevel
                            && source.getDirectEntity() != null) {
                        return IcefairShields.onAttackDamage(serverLevel, player, source);
                    }
                    // 其余物理/环境伤害（摔落、火焰环境、窒息、药水效果等）：免疫
                    return false;
                }
            }
            return true;
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                SizeCommand.register(dispatcher));

        // 玩家断开连接：清理按 UUID 记录的瞬态状态（充能球/阵法/法阵/施法模式，W01 4.4）
        PlayerStateCleanup.register();

        // W36：进服时把该玩家在当前存档里的探测器状态同步到客户端
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                ManaDetectorSettingsPayload.sync(handler.getPlayer()));

        // 角色持久化：服务器启动（进入/重进世界）载入，停止时再写入，保证退出重进仍保留
        ServerLifecycleEvents.SERVER_STARTED.register(RoleStore::load);
        // W25：玩家魔法熟练度（世界存档级玩家数据，每 5 秒批量写盘）
        ServerLifecycleEvents.SERVER_STARTED.register(
                com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyStore::load);
        // W36：魔力值探测器状态跟随存档
        ServerLifecycleEvents.SERVER_STARTED.register(
                com.mugewrayce.sizeadjuster.magic.mana.ManaDetectorSettingsStore::load);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            RoleStore.save(server);
            com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyStore.save(server);
            com.mugewrayce.sizeadjuster.magic.mana.ManaDetectorSettingsStore.save(server);
            FlashLightTracker.clearAll(server);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            com.mugewrayce.sizeadjuster.magic.exam.ExamManager.reset();
            com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyStore.clearAll();
            com.mugewrayce.sizeadjuster.magic.mana.ManaDetectorSettingsStore.clearAll();
            ManaLock.clearAll();
            ManaTicker.reset();
            TimePauseZone.clearAll();
            FlashLightTracker.clearAll();
        });

        // 学习证编号计数器（W06）：服务器启动时载入，发号时先原子落盘
        ServerLifecycleEvents.SERVER_STARTED.register(CertCounter::load);

        // 区块魔力（W13）：每秒结算（自然恢复 + 指定迁移）；不持久化，启动即回到最大值
        ManaTicker.register();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> ManaStorage.resetAll());

        // W14b：时间暂停区域检查（每秒魔力/移动失效）与闪光光源回收
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            TimePauseZone.tick(server);
            FlashLightTracker.tick(server);
            // W25：熟练度标脏后每 5 秒落盘一次
            com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyStore.tick(server);
            // W36：探测器状态同样每 5 秒批量落盘
            com.mugewrayce.sizeadjuster.magic.mana.ManaDetectorSettingsStore.tick(server);
        });

        LOGGER.info("mugewrayce mod initialized.");
    }
}
