package com.mugewrayce.sizeadjuster.block;

import com.mojang.serialization.MapCodec;
import com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyService;
import com.mugewrayce.sizeadjuster.payload.ProficiencySnapshotPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 感知水晶（W25）：8×12×8 px 的非完整方块，只在 {@code crystal_rich_cave} 富集洞穴生成。
 *
 * <p>右键不打开容器菜单：服务端直接读 {@code ProficiencyStore} 并把三维熟练度快照
 * （S2C {@link ProficiencySnapshotPayload}）发给玩家，客户端收到后打开只读界面。
 * 没有 BlockEntity，走远 / 方块被破坏不影响已打开的界面。</p>
 *
 * <p>碰撞箱 / 轮廓箱均按 0.25~0.75 的水平范围、0~0.75 的高度；属性（硬度 1.5 / 抗爆 6 /
 * 镐类 / 紫水晶音效 / 不发光）在 {@code BlockRegistry} 里给。</p>
 */
public class PerceptionCrystalBlock extends Block {

    public static final MapCodec<PerceptionCrystalBlock> CODEC =
            BlockBehaviour.simpleCodec(PerceptionCrystalBlock::new);

    /** 模型包围盒 8×12×8 px → 0.5×0.75×0.5 方块。 */
    private static final VoxelShape SHAPE = Shapes.box(0.25D, 0.0D, 0.25D, 0.75D, 0.75D, 0.75D);

    public PerceptionCrystalBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                           CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hitResult) {
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
            int[] values = ProficiencyService.snapshot(serverPlayer);
            ServerPlayNetworking.send(serverPlayer, new ProficiencySnapshotPayload(
                    values[0], values[1], values[2], values[3], values[4],
                    ProficiencyService.isInfinity(serverPlayer)));
        }
        return InteractionResult.SUCCESS;
    }
}
