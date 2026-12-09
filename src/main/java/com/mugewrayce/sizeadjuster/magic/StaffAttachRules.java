package com.mugewrayce.sizeadjuster.magic;

import com.mugewrayce.sizeadjuster.component.CertData;
import com.mugewrayce.sizeadjuster.component.CertEntry;
import com.mugewrayce.sizeadjuster.component.StaffData;
import com.mugewrayce.sizeadjuster.component.StaffSelectionData;

import java.util.ArrayList;
import java.util.List;

/**
 * 普通魔法杖的绑定 / 附加 / 升级纯函数（W10）。
 *
 * <p>只做数据变换，不读 GUI、不扣魔力、不消耗物品；服务端菜单负责判定与消耗。
 * 法杖只能附加自然魔法（草案 §3.16）；起源 / 净化条目一律过滤。</p>
 *
 * <p>W24：法杖的 {@code entries} 是快照，学习证变化后由 {@code util.StaffSync} 调
 * {@link #sync} 刷新，而不是要求玩家再放一次附加台。</p>
 */
public final class StaffAttachRules {

    private StaffAttachRules() {
    }

    /** 只保留自然魔法条目（按 {@link MagicSystem#NATURAL} 判定）。 */
    public static List<CertEntry> naturalEntries(List<CertEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<CertEntry> result = new ArrayList<>();
        for (CertEntry entry : entries) {
            MagicType type = MagicType.fromId(entry.type());
            if (type != null && type.system() == MagicSystem.NATURAL) {
                result.add(entry);
            }
        }
        return List.copyOf(result);
    }

    /** 合成魔法杖：绑学习证编号，并复制该证里的自然魔法条目（新杖自动同步默认开）。 */
    public static StaffData bindCert(CertData cert) {
        return new StaffData(cert.no(), naturalEntries(cert.entries()), true);
    }

    /**
     * 新合成法杖的默认施法选择（W17）：合成后不按 i 键也能直接右键。
     *
     * <ol>
     *   <li>该证第一条“自然系 + 点式”条目 → {@code (type, "point", "")}；</li>
     *   <li>没有点式（闪光证只有技能）→ 该证第一条技能 → {@code (type, "skill", skillId)}；</li>
     *   <li>都没有 → {@link StaffSelectionData#DEFAULT}（保持未选择）。</li>
     * </ol>
     *
     * <p>只影响新合成的法杖；已存在的法杖不动。</p>
     */
    public static StaffSelectionData defaultSelection(CertData cert) {
        List<CertEntry> entries = cert == null ? List.of() : naturalEntries(cert.entries());
        for (CertEntry entry : entries) {
            if (CastMode.POINT.id().equals(entry.mode())) {
                return new StaffSelectionData(entry.type(), entry.mode(), entry.sub());
            }
        }
        for (CertEntry entry : entries) {
            if (CastMode.SKILL.id().equals(entry.mode())) {
                return new StaffSelectionData(entry.type(), entry.mode(), entry.sub());
            }
        }
        return StaffSelectionData.DEFAULT;
    }

    /**
     * 把学习证里尚未在法杖上的自然魔法条目加进去；同一条目只升不降。
     */
    public static StaffData merge(StaffData staff, CertData cert) {
        List<CertEntry> merged = new ArrayList<>(staff.entries());
        for (CertEntry candidate : naturalEntries(cert.entries())) {
            int existing = indexOf(merged, candidate);
            if (existing < 0) {
                merged.add(candidate);
            } else if (candidate.level() > merged.get(existing).level()) {
                merged.set(existing, candidate);
            }
        }
        return new StaffData(staff.boundCertNo(), merged, staff.autoSync());
    }

    /**
     * W24：按学习证刷新已绑定法杖的条目快照。
     *
     * <p>编号不一致 / 任一为 null / {@code boundCertNo <= 0} 时原样返回（未绑定法杖由附加台
     * 首次绑定，不在这里改编号）。刷新结果以学习证的自然魔法条目为准，只升不降的同条目
     * 合并交给 {@link #merge}；本方法用于“证变了，法杖跟着变”。</p>
     */
    public static StaffData sync(StaffData staff, CertData cert) {
        if (staff == null || cert == null
                || staff.boundCertNo() <= 0
                || staff.boundCertNo() != cert.no()) {
            return staff;
        }
        return new StaffData(staff.boundCertNo(), naturalEntries(cert.entries()), staff.autoSync());
    }

    /** 合并前后是否有条目变化（用于“没有可附加的新内容”）。 */
    public static boolean hasChange(StaffData before, StaffData after) {
        return before.boundCertNo() != after.boundCertNo()
                || !before.entries().equals(after.entries());
    }

    private static int indexOf(List<CertEntry> entries, CertEntry candidate) {
        for (int i = 0; i < entries.size(); i++) {
            CertEntry existing = entries.get(i);
            if (same(existing.type(), candidate.type())
                    && same(existing.mode(), candidate.mode())
                    && same(existing.sub(), candidate.sub())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
