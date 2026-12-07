package com.shanji.server.common;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * v1.34.1：分类口径统一。
 *
 * <p>账本内部存的是 key（dining/transport/…），客户端用中文 label 展示。
 * MCP 工具描述里写的是中文示例，外部 Agent 很自然会传「餐饮」；
 * 原实现直接拿「餐饮」和库里的 {@code dining} 比，过滤恒为空，
 * 写操作还会把中文 label 原样存进账本。
 *
 * <p>这里把中文 label / 英文 key 统一成 key；未知值原样保留，
 * 不静默改写自定义分类（宁可查到 0，也不改用户数据语义）。
 */
public final class Categories {

    /** 支出分类 key，与客户端 Categories.all 一一对应 */
    public static final Set<String> EXPENSE = Set.of(
        "dining", "transport", "shopping", "daily",
        "entertainment", "health", "education", "other");

    /** 收入分类 key，与客户端 Categories.income 一一对应（A19 起 in_ 前缀隔离） */
    public static final Set<String> INCOME = Set.of(
        "in_salary", "in_bonus", "in_parttime", "in_invest",
        "in_reimburse", "in_gift", "in_other");

    private static final Map<String, String> LABELS = Map.ofEntries(
        Map.entry("餐饮", "dining"),
        Map.entry("交通", "transport"),
        Map.entry("购物", "shopping"),
        Map.entry("日用", "daily"),
        Map.entry("娱乐", "entertainment"),
        Map.entry("医疗", "health"),
        Map.entry("学习", "education"),
        Map.entry("其他", "other"),
        Map.entry("工资", "in_salary"),
        Map.entry("奖金", "in_bonus"),
        Map.entry("兼职", "in_parttime"),
        Map.entry("理财", "in_invest"),
        Map.entry("报销", "in_reimburse"),
        Map.entry("红包礼金", "in_gift"),
        Map.entry("其他收入", "in_other"));

    private Categories() {}

    /** 中文 label 或英文 key → key；空串原样返回；未知值原样返回。 */
    public static String normalize(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        String label = LABELS.get(s);
        if (label != null) return label;
        String lower = s.toLowerCase(Locale.ROOT);
        if (EXPENSE.contains(lower) || INCOME.contains(lower)) return lower;
        return s;
    }
}