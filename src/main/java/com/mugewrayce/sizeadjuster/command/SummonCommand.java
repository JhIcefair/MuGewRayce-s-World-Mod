package com.mugewrayce.sizeadjuster.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mugewrayce.sizeadjuster.entity.ModEntities;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.EntitySpawnReason;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * W18 新功能：召唤“没有生命的魔法体”。
 *
 * <pre>
 * /mugewrayce summon lifeless_magic_body [目标玩家]
 * </pre>
 *
 * <ul>
 *   <li>与原版 {@code /summon} 一致：一次调用只生成 <b>1 只</b>，没有数量参数（W24）；</li>
 *   <li>目标省略 = 自己，填了 = 该玩家脚下；</li>
 *   <li>权限与 {@code itemgive} 同级（{@code COMMANDS_GAMEMASTER}）。</li>
 * </ul>
 */
public final class SummonCommand {

    private SummonCommand() {
    }

    /** 生成 {@code summon} 分支，由 {@link SizeCommand} 挂到 {@code /mugewrayce} 根指令下。 */
    public static LiteralArgumentBuilder<CommandSourceStack> branch() {
        return literal("summon")
                .requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))
                .then(literal("lifeless_magic_body")
                        .executes(ctx -> summon(ctx, ctx.getSource().getPlayerOrException()))
                        .then(argument("target", EntityArgument.player())
                                .executes(ctx -> summon(ctx, EntityArgument.getPlayer(ctx, "target"))))
                );
    }

    /** W24：一次只召唤 1 只（不再循环数量）。 */
    private static int summon(CommandContext<CommandSourceStack> ctx, ServerPlayer target) {
        if (!(target.level() instanceof ServerLevel level)) {
            ctx.getSource().sendFailure(Component.translatable("command.mugewrayce.summon.failed"));
            return 0;
        }
        BlockPos pos = target.blockPosition();
        if (ModEntities.LIFELESS_MAGIC_BODY.spawn(level, pos, EntitySpawnReason.COMMAND) == null) {
            ctx.getSource().sendFailure(Component.translatable("command.mugewrayce.summon.failed"));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable(
                "command.mugewrayce.summon.given", 1, target.getDisplayName()), false);
        return 1;
    }
}
