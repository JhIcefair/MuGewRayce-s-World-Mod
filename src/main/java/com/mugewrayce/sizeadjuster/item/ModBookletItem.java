package com.mugewrayce.sizeadjuster.item;

import com.mugewrayce.sizeadjuster.clientbridge.ScreenOpenerHolder;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/**
 * 模组介绍册：独立物品，右键<b>直接</b>打开三栏介绍册 GUI。
 *
 * <p>与柃之册的区别：柃之册先打开功能选择 GUI，再点“模组介绍册”进入二级界面；
 * 本物品不经过一级界面，右键即打开 {@code BookletScreen}。柃之册中的入口仍然保留，
 * 两者最终打开的是同一个介绍册 GUI。</p>
 *
 * <p>GUI 打开走 {@link ScreenOpenerHolder} 客户端桥接；服务端无事可做，返回 SUCCESS。</p>
 */
public class ModBookletItem extends Item {

    public ModBookletItem(Item.Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) {
            ScreenOpenerHolder.openModBooklet();
        }
        return InteractionResult.SUCCESS;
    }
}
