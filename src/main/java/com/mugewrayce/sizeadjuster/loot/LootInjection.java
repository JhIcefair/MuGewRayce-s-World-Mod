package com.mugewrayce.sizeadjuster.loot;

import com.mugewrayce.sizeadjuster.component.AttachmentBookData;
import com.mugewrayce.sizeadjuster.component.ModComponents;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.item.ModItems;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetComponentsFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceCondition;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;

/**
 * W24：把魔法书 / 魔法附加书 / 生命迁移石注入原版结构奖励箱（{@code minecraft:chests/*}）。
 *
 * <p>四件物品原本没有配方，生存模式只能靠指令；本轮改为“结构箱开出 + 创造 / 指令仍可取”。
 * 概率与数量：</p>
 *
 * <ul>
 *   <li>魔法书：整箱 <b>0.25%</b>，最多 1 个；</li>
 *   <li>魔法附加书：<b>两个独立的 1.5% 池</b>，每池最多 1 本 → 最多 2 本，
 *       “至少 1 本”≈ 2.9775%；两本各自独立 roll 等级，权重 <b>I 60 / II 30 / III 10</b>；</li>
 *   <li>生命迁移石：整箱 <b>5%</b>，最多 1 个；</li>
 *   <li>模组介绍册：仅<b>村庄箱子</b>（{@code minecraft:chests/village/*}）<b>50%</b>，每箱最多 1 个。</li>
 * </ul>
 *
 * <p>只改 {@code LootTable.Builder}（不写 JSON）：资源重载时重新注入，不会重复累积；
 * 所有池 {@code rolls = 1}，因此“最多 N 个”由池数天然保证。</p>
 */
public final class LootInjection {

    /** 魔法书：整箱 0.25%。 */
    private static final float MAGIC_BOOK_CHANCE = 0.0025F;
    /** 魔法附加书：每个池 1.5%，两个池各自独立判定。 */
    private static final float ATTACHMENT_BOOK_CHANCE = 0.015F;
    /** 生命迁移石：整箱 5%。 */
    private static final float LIFE_STONE_CHANCE = 0.05F;
    /** 模组介绍册：仅村庄箱子，整箱 50%。 */
    private static final float MOD_BOOKLET_CHANCE = 0.50F;
    /** 附加书等级权重：下标 0=I、1=II、2=III。 */
    private static final int[] ATTACHMENT_WEIGHTS = {60, 30, 10};

    private LootInjection() {
    }

    public static void register() {
        LootTableEvents.MODIFY.register((key, table, source, registries) -> {
            Identifier id = key.identifier();
            if (!id.getNamespace().equals("minecraft") || !id.getPath().startsWith("chests/")) {
                return;
            }
            table.withPool(singleItemPool(MagicItems.magicBook, MAGIC_BOOK_CHANCE));
            // 两个独立池：最多 2 本，且两本的等级各自 roll
            table.withPool(attachmentBookPool());
            table.withPool(attachmentBookPool());
            table.withPool(singleItemPool(MagicItems.lifeMigrationStone, LIFE_STONE_CHANCE));
            // 模组介绍册只进村庄箱子：一个 rolls=1 的池，命中最多 1 本。
            if (id.getPath().startsWith("chests/village/")) {
                table.withPool(singleItemPool(ModItems.modBooklet, MOD_BOOKLET_CHANCE));
            }
        });
    }

    /** 单个物品池：整池按概率判定，命中给 1 个。 */
    private static LootPool.Builder singleItemPool(ItemLike item, float chance) {
        return LootPool.lootPool()
                .setRolls(ConstantValue.exactly(1.0F))
                .when(LootItemRandomChanceCondition.randomChance(chance))
                .add(LootItem.lootTableItem(item));
    }

    /** 附加书池：一次只出 1 本，等级按 60 / 30 / 10 加权。 */
    private static LootPool.Builder attachmentBookPool() {
        LootPool.Builder pool = LootPool.lootPool()
                .setRolls(ConstantValue.exactly(1.0F))
                .when(LootItemRandomChanceCondition.randomChance(ATTACHMENT_BOOK_CHANCE));
        for (int level = 1; level <= 3; level++) {
            pool.add(LootItem.lootTableItem(MagicItems.attachmentBook)
                    .setWeight(ATTACHMENT_WEIGHTS[level - 1])
                    .apply(SetComponentsFunction.setComponent(
                            ModComponents.ATTACHMENT_BOOK_DATA, new AttachmentBookData(level))));
        }
        return pool;
    }
}
