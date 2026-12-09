package com.mugewrayce.sizeadjuster.util;

import com.mugewrayce.sizeadjuster.component.CertData;
import com.mugewrayce.sizeadjuster.component.CertEntry;
import com.mugewrayce.sizeadjuster.component.ModComponents;
import com.mugewrayce.sizeadjuster.component.StaffData;
import com.mugewrayce.sizeadjuster.component.StaffSelectionData;
import com.mugewrayce.sizeadjuster.item.MagicStaffItem;
import com.mugewrayce.sizeadjuster.magic.MagicDataRules;
import com.mugewrayce.sizeadjuster.magic.StaffAttachRules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * 学习证 → 法杖的同步（W24 自动；W25 加每把法杖的开关与手动同步）。
 *
 * <p>法杖上的 {@code staff_data.entries} 只是绑定 / 同步时的快照；学习证在讲台升级后
 * 不要求玩家再把法杖放一次附加台。三条路径：</p>
 *
 * <ol>
 *   <li>{@link #syncCarried}：讲台写完学习证后，刷新该玩家背包（含盔甲 / 副手）里
 *       所有 {@code boundCertNo} 相同的法杖；变化时广播一次背包。</li>
 *   <li>{@link #refreshFromCarried}：施法前的兜底——法杖曾在箱子里、证已升级，
 *       取回后第一次右键按背包里的同编号有效证刷新这一把（不广播整包）。</li>
 *   <li>{@link #forceSync}：W25 手动同步——忽略 {@code autoSync=false}，界面按钮触发。</li>
 * </ol>
 *
 * <p>{@code autoSync=false} 的法杖跳过前两条路径（仍可用旧条目施法），只响应手动同步。
 * 不做全局索引：箱子、展示框、别人背包里的法杖不会立刻变。</p>
 */
public final class StaffSync {

    private StaffSync() {
    }

    /** 刷新该玩家身上所有绑定到 {@code cert} 编号且开启自动同步的法杖（讲台更新学习证后调用）。 */
    public static void syncCarried(ServerPlayer player, CertData cert) {
        if (player == null || cert == null) {
            return;
        }
        Inventory inventory = player.getInventory();
        boolean changed = false;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!(stack.getItem() instanceof MagicStaffItem)) {
                continue;
            }
            changed |= syncStack(stack, cert, true);
        }
        if (changed) {
            ComponentSync.markChanged(player);
        }
    }

    /** 施法前兜底：用玩家背包里同编号的有效学习证刷新传入的这一把法杖（尊重自动同步开关）。 */
    public static void refreshFromCarried(ServerPlayer player, ItemStack staffStack) {
        if (player == null || staffStack == null || staffStack.isEmpty()) {
            return;
        }
        StaffData staff = staffStack.getOrDefault(ModComponents.STAFF_DATA, StaffData.DEFAULT);
        int certNo = staff.boundCertNo();
        if (certNo <= 0) {
            return;
        }
        Inventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            CertData cert = inventory.getItem(i).get(ModComponents.CERT_DATA);
            if (cert == null || cert.no() != certNo || !MagicDataRules.isValidCert(cert)) {
                continue;
            }
            syncStack(staffStack, cert, true);
            return;
        }
    }

    /**
     * W25：手动同步——不管 {@code autoSync}，找到同编号有效学习证就刷新这一把。
     *
     * @return 找到学习证并执行了同步（无论条目是否有变化）返回 true；未绑定 / 没找到证返回 false
     */
    public static boolean forceSync(ServerPlayer player, ItemStack staffStack) {
        if (player == null || staffStack == null || staffStack.isEmpty()) {
            return false;
        }
        StaffData staff = staffStack.getOrDefault(ModComponents.STAFF_DATA, StaffData.DEFAULT);
        int certNo = staff.boundCertNo();
        if (certNo <= 0) {
            return false;
        }
        Inventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            CertData cert = inventory.getItem(i).get(ModComponents.CERT_DATA);
            if (cert == null || cert.no() != certNo || !MagicDataRules.isValidCert(cert)) {
                continue;
            }
            if (syncStack(staffStack, cert, false)) {
                ComponentSync.markChanged(player);
            }
            return true;
        }
        return false;
    }

    /**
     * 同步单个法杖栈：编号一致才动；条目变化写回 {@code STAFF_DATA}，
     * 原选择已不在新条目里时回退到该证的默认选择。返回是否有变化。
     *
     * @param respectAutoSync true = {@code autoSync=false} 时跳过（自动路径）；
     *                        false = 手动同步，强制刷新
     */
    private static boolean syncStack(ItemStack stack, CertData cert, boolean respectAutoSync) {
        StaffData before = stack.getOrDefault(ModComponents.STAFF_DATA, StaffData.DEFAULT);
        if (before.boundCertNo() <= 0 || before.boundCertNo() != cert.no()) {
            return false;
        }
        if (respectAutoSync && !before.autoSync()) {
            return false;
        }
        boolean changed = false;
        StaffData after = StaffAttachRules.sync(before, cert);
        if (!after.equals(before)) {
            stack.set(ModComponents.STAFF_DATA, after);
            changed = true;
        }
        StaffSelectionData selection = stack.getOrDefault(
                ModComponents.STAFF_SELECTION_DATA, StaffSelectionData.DEFAULT);
        if (!selection.isEmpty() && !hasEntry(after, selection)) {
            stack.set(ModComponents.STAFF_SELECTION_DATA, StaffAttachRules.defaultSelection(cert));
            changed = true;
        }
        return changed;
    }

    private static boolean hasEntry(StaffData staff, StaffSelectionData selection) {
        for (CertEntry entry : staff.entries()) {
            if (entry.type().equals(selection.type())
                    && entry.mode().equals(selection.mode())
                    && entry.sub().equals(selection.sub())) {
                return true;
            }
        }
        return false;
    }
}
