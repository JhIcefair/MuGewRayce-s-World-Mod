package com.mugewrayce.sizeadjuster.item;

import com.mugewrayce.sizeadjuster.clientbridge.ScreenOpenerHolder;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/**
 * 魔力值探测器（W12 注册；W24 取消右键 GUI；W25 右键探测富集区）。
 *
 * <p>手持（主手或副手）时客户端 HUD 每秒显示 5×5 区块魔力；主手 + I 键打开探测器设置
 * （HUD 开关 / 富集区开关）。主手右键：开关开启时向服务端请求一次富集区查找，
 * 客户端只在屏幕中心显示指向符号；开关关闭时 action bar 提示未启用。
 * 公共物品类不直接引用客户端类，走 {@link ScreenOpenerHolder} 桥接。</p>
 */
public class ManaDetectorItem extends Item {

    public ManaDetectorItem(Item.Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide() && hand == InteractionHand.MAIN_HAND) {
            ScreenOpenerHolder.requestManaDetectorZoneScan();
        }
        return InteractionResult.SUCCESS;
    }
}
