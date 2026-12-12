package com.mugewrayce.sizeadjuster.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 模组介绍册数据源：从 jar 内 {@code /assets/mugewrayce-mod/booklet/<id>.txt} 读取并解析。
 *
 * <p>文件是<b>纯文本</b>，不使用 Markdown 语法。格式约定：</p>
 * <ul>
 *   <li>首个非空行：整册标题（不再带 {@code #}）；</li>
 *   <li>{@code ==== 标题 ====}：划分节；</li>
 *   <li>{@code ■ 小标题}：节内小标题（由 {@link BookletScreen} 着色显示）；</li>
 *   <li>其余行原样作为正文，列表使用 {@code •}，表格已拆成“标签 + 　列名：值”的普通文本行。</li>
 * </ul>
 *
 * <p>08 / 09 / 12 三份没有节标记，解析后生成一个标题为空的“正文”节。</p>
 *
 * <p>任何读取 / 解析失败都只记 debug 日志并返回空节列表，不能让客户端崩掉。</p>
 */
public final class BookletRepository {

    private static final Logger LOGGER = LoggerFactory.getLogger("mugewrayce-mod/booklet");

    private static final String ROOT = "/assets/mugewrayce-mod/booklet/";

    /** 介绍册 13 份文件的 id（即去掉 .md 的文件名），顺序与显示顺序一致。 */
    public static final List<String> FILE_IDS = List.of(
            "01-模组概述",
            "02-快速开始",
            "03-魔法体系概述",
            "04-魔法类型",
            "05-物品",
            "06-方块",
            "07-生物和角色",
            "08-多方块结构（未来）",
            "09-空间维度（未来）",
            "10-生物群系",
            "11-指令",
            "12-考试或试炼",
            "13-其他");

    private static volatile List<BookletFile> cached;

    private BookletRepository() {
    }

    /** 一个二级标题及其下的正文行。title 为空表示“正文”（无二级标题的文件）。 */
    public record Section(String title, List<String> lines) {
    }

    /** 一份介绍册文件。id 为去扩展名的文件名，title 为 {@code # } 行（缺失时回退为 id）。 */
    public record BookletFile(String id, String title, List<Section> sections) {
    }

    /** 读取全部 13 份介绍册（结果缓存；读取失败的文件返回空节列表）。 */
    public static List<BookletFile> files() {
        List<BookletFile> local = cached;
        if (local == null) {
            synchronized (BookletRepository.class) {
                local = cached;
                if (local == null) {
                    List<BookletFile> loaded = new ArrayList<>(FILE_IDS.size());
                    for (String id : FILE_IDS) {
                        loaded.add(load(id));
                    }
                    local = List.copyOf(loaded);
                    cached = local;
                }
            }
        }
        return local;
    }

    private static BookletFile load(String id) {
        String path = ROOT + id + ".txt";
        try (InputStream in = BookletRepository.class.getResourceAsStream(path)) {
            if (in == null) {
                LOGGER.debug("介绍册缺少资源：{}", path);
                return new BookletFile(id, id, List.of());
            }
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return parse(id, raw);
        } catch (Exception e) {
            LOGGER.debug("介绍册读取失败：{}（{}）", path, e.toString());
            return new BookletFile(id, id, List.of());
        }
    }

    private static BookletFile parse(String id, String raw) {
        String content = raw;
        if (!content.isEmpty() && content.charAt(0) == '\uFEFF') {
            content = content.substring(1);
        }
        String[] lines = content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);

        int index = 0;
        while (index < lines.length && lines[index].trim().isEmpty()) {
            index++;
        }

        String title = id;
        if (index < lines.length) {
            String first = lines[index].trim();
            // 兼容旧的 Markdown 标题：新资源本身不带 '#'。
            if (first.startsWith("# ")) {
                title = first.substring(2).trim();
                index++;
            } else if (!first.isEmpty()) {
                title = first;
                index++;
            }
        }

        List<Section> sections = new ArrayList<>();
        List<String> preamble = new ArrayList<>();
        String currentTitle = null;
        List<String> currentLines = new ArrayList<>();

        for (int i = index; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            String sectionTitle = sectionTitle(trimmed);
            if (sectionTitle != null) {
                if (currentTitle != null) {
                    sections.add(new Section(currentTitle, trimBlank(currentLines)));
                }
                currentTitle = sectionTitle;
                currentLines = new ArrayList<>();
            } else if (currentTitle == null) {
                preamble.add(line);
            } else {
                currentLines.add(line);
            }
        }
        if (currentTitle != null) {
            sections.add(new Section(currentTitle, trimBlank(currentLines)));
        }

        if (sections.isEmpty()) {
            // 无节标记的文件：除标题外的全部行归入“正文”节。
            sections.add(new Section("", trimBlank(preamble)));
        } else {
            List<String> preface = trimBlank(preamble);
            if (!preface.isEmpty()) {
                // 有节标记的文件：开头引导内容并入第一节，保证中列只显示节标题。
                Section first = sections.get(0);
                List<String> merged = new ArrayList<>(preface);
                merged.add("");
                merged.addAll(first.lines());
                sections.set(0, new Section(first.title(), trimBlank(merged)));
            }
        }

        return new BookletFile(id, title, List.copyOf(sections));
    }

    /** 识别 {@code ==== 标题 ====}；不是节标记时返回 null。 */
    private static String sectionTitle(String trimmed) {
        if (trimmed.length() < 9 || !trimmed.startsWith("====") || !trimmed.endsWith("====")) {
            return null;
        }
        return trimmed.substring(4, trimmed.length() - 4).trim();
    }

    /** 去掉首尾空行（不修改传入列表，返回不可变副本）。 */
    private static List<String> trimBlank(List<String> lines) {
        int start = 0;
        int end = lines.size();
        while (start < end && lines.get(start).trim().isEmpty()) {
            start++;
        }
        while (end > start && lines.get(end - 1).trim().isEmpty()) {
            end--;
        }
        return List.copyOf(lines.subList(start, end));
    }
}
