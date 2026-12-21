package com.mugewrayce.sizeadjuster.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mugewrayce.sizeadjuster.util.PlayerRoles;
import com.mugewrayce.sizeadjuster.util.SizeAttributes;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * /mugewrayce 指令：
 * - size：玩家尺寸（adjust/reset/special/status）；
 *   /mugewrayce size special <特殊组> [目标玩家]      —— 特殊尺寸组合，目前仅 icefair（W24）
 * - entity：特殊角色切换——
 *   /mugewrayce entity default [目标玩家]             —— 默认角色（完全没有任何变化）
 *   /mugewrayce entity magic [目标玩家]               —— 魔法体（物理免疫）
 *   /mugewrayce entity special <特殊角色> [目标玩家]   —— 特殊角色
 *     （"特殊"下再增一字段选择采用哪种，目前仅 icefair，将来新增直接追加）。
 * - itemgive：2.0.0 物品指令获取入口（itemgive <id> [数量] [目标玩家]，只给本模组物品），见 ItemCommand。
 */
public class SizeCommand {

    private static final SuggestionProvider<CommandSourceStack> SPECIAL_SIZE_SUGGESTIONS =
            SuggestionProviders.serverOnly((server, ctx, builder) ->
                    SuggestionContext.suggest(SizeAttributes.SPECIAL_IDS, builder));

    private static final SuggestionProvider<CommandSourceStack> SPECIAL_ROLE_SUGGESTIONS =
            SuggestionProviders.serverOnly((server, ctx, builder) ->
                    SuggestionContext.suggest(PlayerRoles.SPECIAL_IDS, builder));

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("mugewrayce")
            .then(literal("size")
                .then(literal("reset")
                    .executes(ctx -> executeReset(ctx.getSource().getPlayerOrException()))
                    .then(argument("target", EntityArgument.player())
                        .executes(ctx -> executeReset(EntityArgument.getPlayer(ctx, "target")))
                    )
                )
                .then(literal("adjust")
                    .then(argument("height", IntegerArgument.integer(10, 1000))
                        .executes(ctx -> executeAdjust(ctx.getSource().getPlayerOrException(),
                                IntegerArgument.getInteger(ctx, "height")))
                        .then(argument("target", EntityArgument.player())
                            .executes(ctx -> executeAdjust(EntityArgument.getPlayer(ctx, "target"),
                                    IntegerArgument.getInteger(ctx, "height")))
                        )
                    )
                )
                .then(literal("special")
                    // W24：必须带 <特殊组>（目前只有 icefair），不再支持无参数写法
                    .then(argument("specialId", StringArgument.word())
                        .suggests(SPECIAL_SIZE_SUGGESTIONS)
                        .executes(ctx -> executeSpecial(ctx.getSource().getPlayerOrException(),
                                StringArgument.getString(ctx, "specialId")))
                        .then(argument("target", EntityArgument.player())
                            .executes(ctx -> executeSpecial(EntityArgument.getPlayer(ctx, "target"),
                                    StringArgument.getString(ctx, "specialId")))
                        )
                    )
                )
                .then(literal("status")
                    .executes(ctx -> executeStatus(ctx.getSource().getPlayerOrException()))
                    .then(argument("target", EntityArgument.player())
                        .executes(ctx -> executeStatus(EntityArgument.getPlayer(ctx, "target")))
                    )
                )
            )
            .then(literal("entity")
                .then(literal("default")
                    .executes(ctx -> executeRole(ctx.getSource().getPlayerOrException(),
                            PlayerRoles.ROLE_DEFAULT))
                    .then(argument("target", EntityArgument.player())
                        .executes(ctx -> executeRole(EntityArgument.getPlayer(ctx, "target"),
                                PlayerRoles.ROLE_DEFAULT))
                    )
                )
                .then(literal("magic")
                    .executes(ctx -> executeRole(ctx.getSource().getPlayerOrException(),
                            PlayerRoles.ROLE_MAGIC_BODY))
                    .then(argument("target", EntityArgument.player())
                        .executes(ctx -> executeRole(EntityArgument.getPlayer(ctx, "target"),
                                PlayerRoles.ROLE_MAGIC_BODY))
                    )
                )
                .then(literal("special")
                    .then(argument("specialId", StringArgument.word())
                        .suggests(SPECIAL_ROLE_SUGGESTIONS)
                        .executes(ctx -> executeSpecialRole(ctx, ctx.getSource().getPlayerOrException()))
                        .then(argument("target", EntityArgument.player())
                            .executes(ctx -> executeSpecialRole(ctx, EntityArgument.getPlayer(ctx, "target")))
                        )
                    )
                )
            )
            // 2.0.0 物品指令获取入口（草案 §14.9）：/mugewrayce itemgive <id> [数量] [目标]
            .then(ItemCommand.branch())
            // W18：召唤没有生命的魔法体：/mugewrayce summon lifeless_magic_body
            // （W24 一次 1 只；W25 删除目标玩家字段，只在执行者脚下生成）
            .then(SummonCommand.branch())
        );
    }

    /** "special" 分支：按特殊角色字段名解析并切换。 */
    private static int executeSpecialRole(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
        String id = StringArgument.getString(ctx, "specialId");
        int index = PlayerRoles.SPECIAL_IDS.indexOf(id);
        if (index < 0) {
            player.sendSystemMessage(Component.literal(
                    "未知特殊角色：" + id + "（目前可选：" + String.join("/", PlayerRoles.SPECIAL_IDS) + "）"));
            return 0;
        }
        return executeRole(player, PlayerRoles.specialCode(index));
    }

    private static int executeRole(ServerPlayer player, int role) {
        PlayerRoles.applyRole(player, role);
        player.sendSystemMessage(Component.literal("已切换角色：" + PlayerRoles.roleLabel(role)));
        return 1;
    }

    private static int executeReset(ServerPlayer player) {
        SizeAttributes.resetToDefault(player);
        player.sendSystemMessage(Component.literal("已恢复默认尺寸"));
        return 1;
    }

    private static int executeAdjust(ServerPlayer player, int heightCm) {
        if (!SizeAttributes.isHeightAllowed(heightCm)) {
            player.sendSystemMessage(Component.literal("身高必须在 10 到 1000 之间"));
            return 0;
        }
        SizeAttributes.applyHeight(player, heightCm);
        player.sendSystemMessage(Component.literal("身高已调整为 " + heightCm + " cm"));
        return 1;
    }

    /** W24：按特殊组编号应用尺寸组合；未知编号只提示、不改属性。 */
    private static int executeSpecial(ServerPlayer player, String specialId) {
        if (!SizeAttributes.applySpecial(player, specialId)) {
            player.sendSystemMessage(Component.literal(
                    "未知特殊组：" + specialId + "（目前可选：" + String.join("/", SizeAttributes.SPECIAL_IDS) + "）"));
            return 0;
        }
        player.sendSystemMessage(Component.literal("已应用特殊组合"));
        return 1;
    }

    private static int executeStatus(ServerPlayer player) {
        // 多行合并为一条消息，保持原来"一次输出整块状态"的观感
        MutableComponent status = Component.empty();
        List<Component> lines = SizeAttributes.getStatusLines(player);
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                status.append("\n");
            }
            status.append(lines.get(i));
        }
        player.sendSystemMessage(status);
        return 1;
    }
}
