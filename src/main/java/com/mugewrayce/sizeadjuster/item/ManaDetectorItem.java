package com.mugewrayce.sizeadjuster.item;

import net.minecraft.world.item.Item;

/**
 * 魔力值探测器（W12 注册；W24 取消右键 GUI）。
 *
 * <p>现在没有右键行为：主手或副手拿着它时，客户端 {@code ManaDetectorHud} 会在物品栏上方
 * 显示 5×5 区块魔力，每秒向服务端请求一次即时取样；放下即隐藏。物品注册与贴图不变。</p>
 */
public class ManaDetectorItem extends Item {

    public ManaDetectorItem(Item.Properties properties) {
        super(properties);
    }
}
