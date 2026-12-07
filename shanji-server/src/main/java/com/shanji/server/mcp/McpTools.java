package com.shanji.server.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanji.server.common.Categories;
import com.shanji.server.sync.AccountRepo;
import com.shanji.server.sync.BudgetRepo;
import com.shanji.server.sync.FixedRepo;
import com.shanji.server.sync.SyncEntities;
import com.shanji.server.sync.TxRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;

/**
 * v1.27 MCP Server 工具集：把闪记账本能力开放成标准 MCP tools。
 *
 * <p>读类直接查服务端云同步账本（与 AiToolRunner 同口径）；写类遵守 LWW：
 * 新行/改动行都带 {@code updatedAt = now}，手机下次 pull 时自然落库。
 * 写操作只动当前 token 所属用户的数据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpTools {

    private final TxRepo txRepo;
    private final AccountRepo accountRepo;
    private final BudgetRepo budgetRepo;
    private final FixedRepo fixedRepo;
    /** v1.30 D9：/mcp 的读写调用也要落审计，否则"可追溯率 100%"在对外开放这条路上不成立 */
    private final com.shanji.server.ai.AiToolAuditRepo auditRepo;
    private final ObjectMapper json = new ObjectMapper();

    private static final ZoneId ZONE = ZoneId.systemDefault();

    // ---------------------------------------------------------------- schema

    public record ToolDef(String name, String title, String description, Map<String, Object> inputSchema) {}

    /**
     * v1.33：哪些工具是只读的（MCP 标准 {@code annotations.readOnlyHint}）。
     *
     * <p>为什么要声明：客户端（包括闪记自己作为 MCP client 时）无法从工具名推断会不会写账本，
     * 而上游粒度的"只读"又太粗——一个上游里读写混合是常态。按标准把 per-tool 只读声明出来，
     * 客户端才敢只下发读工具，写工具继续留给人工确认。
     *
     * <p>用白名单而不是黑名单：以后新增工具默认按"可写"对待，漏声明只会更保守，
     * 不会因为忘记登记而把写权限放开。
     */
    private static final java.util.Set<String> READ_ONLY_TOOLS = java.util.Set.of(
        "query_transactions", "spending_trend", "monthly_summary",
        "list_accounts", "list_budgets", "list_fixed_expenses");

    /** 给 tools/list 用：这个工具是不是只读（不在这份白名单里的一律按可写处理） */
    public boolean isReadOnly(String name) {
        return READ_ONLY_TOOLS.contains(name);
    }

    private static Map<String, Object> schema(String type, Map<String, Object> props, List<String> required) {
        var m = new LinkedHashMap<String, Object>();
        m.put("type", type);
        if (!props.isEmpty()) m.put("properties", props);
        if (!required.isEmpty()) m.put("required", required);
        m.put("additionalProperties", false);
        return m;
    }

    private static Map<String, Object> p(String type, String desc, String... enums) {
        var m = new LinkedHashMap<String, Object>();
        m.put("type", type);
        m.put("description", desc);
        if (enums.length > 0) m.put("enum", List.of(enums));
        return m;
    }

    public List<ToolDef> all() {
        return List.of(
            new ToolDef("query_transactions", "查账单",
                "按月份/分类/关键词查支出明细，返回笔数、合计与逐笔清单。",
                schema("object", new LinkedHashMap<>() {{
                    put("month", p("string", "月份 YYYY-MM，省略=不限"));
                    put("category", p("string", "分类 key（dining/transport/shopping/daily/entertainment/health/education/other）或中文标签（餐饮/交通/购物/日用/娱乐/医疗/学习/其他）"));
                    put("keyword", p("string", "商户或备注关键词"));
                    put("limit", p("integer", "最多返回多少笔，默认 20"));
                }}, List.of())),
            new ToolDef("spending_trend", "支出趋势",
                "近 N 个月每月支出合计，可按分类过滤。",
                schema("object", new LinkedHashMap<>() {{
                    put("months", p("integer", "月数，默认 3"));
                    put("category", p("string", "分类 key 或中文标签，可省略"));
                }}, List.of())),
            new ToolDef("monthly_summary", "月度总览",
                "某月收入/支出/结余与分类明细。",
                schema("object", new LinkedHashMap<>() {{
                    put("month", p("string", "月份 YYYY-MM，默认本月"));
                }}, List.of())),
            new ToolDef("list_accounts", "账户列表",
                "列出账户及按账本推算的当前余额。",
                schema("object", new LinkedHashMap<>(), List.of())),
            new ToolDef("list_budgets", "预算列表",
                "列出总预算与分类预算。",
                schema("object", new LinkedHashMap<>(), List.of())),
            new ToolDef("list_fixed_expenses", "固定支出",
                "列出周期/订阅类固定支出。",
                schema("object", new LinkedHashMap<>(), List.of())),
            new ToolDef("add_transaction", "记一笔",
                "新增一笔支出/收入。金额为正数；日期默认今天。",
                schema("object", new LinkedHashMap<>() {{
                    put("type", p("string", "expense 或 income", "expense", "income"));
                    put("amount", p("number", "金额（元，正数）"));
                    put("merchant", p("string", "商户/事项"));
                    put("category", p("string", "分类 key（dining/transport/shopping/daily/entertainment/health/education/other）或中文标签（餐饮/交通/购物/日用/娱乐/医疗/学习/其他）"));
                    put("note", p("string", "备注，可省略"));
                    put("date", p("string", "日期 YYYY-MM-DD，默认今天"));
                    put("accountId", p("string", "账户 id，默认 acc_cash"));
                }}, List.of("type", "amount", "merchant", "category"))),
            new ToolDef("update_transaction", "改账单",
                "按 id 修改一笔账单的分类/商户/金额/备注。",
                schema("object", new LinkedHashMap<>() {{
                    put("id", p("string", "账单 id"));
                    put("category", p("string", "新分类 key 或中文标签"));
                    put("merchant", p("string", "新商户"));
                    put("amount", p("number", "新金额"));
                    put("note", p("string", "新备注"));
                }}, List.of("id"))),
            new ToolDef("delete_transaction", "删账单",
                "按 id 软删除一笔账单（同步到手机后消失，可撤销窗口由客户端决定）。",
                schema("object", new LinkedHashMap<>() {{
                    put("id", p("string", "账单 id"));
                }}, List.of("id"))),
            new ToolDef("set_budget", "设预算",
                "设置总预算或某分类的月度预算（元）。",
                schema("object", new LinkedHashMap<>() {{
                    put("scope", p("string", "total 或 category", "total", "category"));
                    put("category", p("string", "scope=category 时必填，分类 key 或中文标签"));
                    put("amount", p("number", "预算金额（元）"));
                }}, List.of("scope", "amount")))
        );
    }

    // ---------------------------------------------------------------- execute

    public String call(Long userId, String name, Map<String, Object> args) throws Exception {
        /*
         * v1.30 D9 收尾：审计必须覆盖「失败」的调用。
         *
         * 原实现把 String result = dispatch(...) 放在 try 之外，工具一抛异常
         * （账单不存在、amount 非法、未知工具……）审计就整条不落库——
         * 而失败的写操作恰恰最需要留痕：谁在什么时候试图改哪条账、为什么没改成。
         *
         * 这里改成 try/catch/finally：
         *   - 成功：ok=1，resultLen=返回内容长度；
         *   - 失败：ok=0，resultLen=异常消息长度，error=异常消息前 300 字，异常原样抛回；
         *   - finally 只做审计写入，不吞异常、不改返回值。
         * 审计写入自身失败仍然只 log.warn：审计是旁路，绝不允许它改变工具调用结果或异常。
         */
        String result = null;
        boolean ok = true;
        String error = "";
        long at = System.currentTimeMillis();
        try {
            result = dispatch(userId, name, args);
            return result;
        } catch (Exception e) {
            ok = false;
            // getMessage 可能为 null（自定义异常没带消息）：退回异常类名，至少留下「哪种失败」
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            throw e;
        } finally {
            // 记的是「谁、用哪个工具、什么参数、成功没有、拿回/报错多少字」，不存结果正文
            // （不把用户账本再抄一份给审计表）。
            try {
                auditRepo.save(com.shanji.server.ai.AiToolAuditEntity.builder()
                    .userId(userId)
                    .toolName(cut(name, 64))
                    .args(cut(safeJson(args), 500))
                    .ok(ok ? 1 : 0)
                    .resultLen(ok
                        ? (result == null ? 0 : result.length())
                        : (error == null ? 0 : error.length()))
                    .error(cut(error, 300))
                    .at(at)
                    .build());
            } catch (Exception e) {
                log.warn("mcp audit write failed (tool={} ok={}): {}", name, ok, e.toString());
            }
        }
    }

    private String dispatch(Long userId, String name, Map<String, Object> args) throws Exception {
        return switch (name) {
            case "query_transactions" -> queryTransactions(userId, args);
            case "spending_trend" -> spendingTrend(userId, args);
            case "monthly_summary" -> monthlySummary(userId, args);
            case "list_accounts" -> listAccounts(userId);
            case "list_budgets" -> listBudgets(userId);
            case "list_fixed_expenses" -> listFixed(userId);
            case "add_transaction" -> addTransaction(userId, args);
            case "update_transaction" -> updateTransaction(userId, args);
            case "delete_transaction" -> deleteTransaction(userId, args);
            case "set_budget" -> setBudget(userId, args);
            default -> throw new IllegalArgumentException("未知工具：" + name);
        };
    }

    // ---------------------------------------------------------------- helpers

    /** 防御性截断（D9）：列宽之外的输入不该让写入失败，也不该静默变成空串 */
    private static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    private String safeJson(Map<String, Object> a) {
        try {
            return json.writeValueAsString(a);
        } catch (Exception e) {
            return "";
        }
    }

    private static String str(Map<String, Object> a, String k) {
        Object v = a.get(k);
        return v == null ? "" : v.toString().trim();
    }

    private static double dbl(Map<String, Object> a, String k, double def) {
        Object v = a.get(k);
        if (v == null) return def;
        try { return Double.parseDouble(v.toString()); } catch (Exception e) { return def; }
    }

    private static int integer(Map<String, Object> a, String k, int def) {
        Object v = a.get(k);
        if (v == null) return def;
        try { return (int) Double.parseDouble(v.toString()); } catch (Exception e) { return def; }
    }

    private static String money(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format("%.2f", v);
    }

    private static String monthOf(long ts) {
        return YearMonth.from(Instant.ofEpochMilli(ts).atZone(ZONE)).toString();
    }

    private List<SyncEntities.TxRecord> liveTxs(Long userId) {
        return txRepo.findByUserIdAndDeletedOrderByTsDesc(userId, 0);
    }

    private String out(Object o) throws Exception {
        return json.writerWithDefaultPrettyPrinter().writeValueAsString(o);
    }

    // ---------------------------------------------------------------- reads

    private String queryTransactions(Long userId, Map<String, Object> a) throws Exception {
        String month = str(a, "month"), category = Categories.normalize(str(a, "category")), keyword = str(a, "keyword");
        int limit = Math.max(1, Math.min(100, integer(a, "limit", 20)));
        var hits = new ArrayList<SyncEntities.TxRecord>();
        for (var t : liveTxs(userId)) {
            if (!"expense".equals(t.getType())) continue;
            if (!month.isBlank() && !month.equals(monthOf(t.getTs()))) continue;
            if (!category.isBlank() && !category.equals(t.getCategory())) continue;
            String m = t.getMerchant() == null ? "" : t.getMerchant();
            String n = t.getNote() == null ? "" : t.getNote();
            if (!keyword.isBlank() && !(m.contains(keyword) || n.contains(keyword))) continue;
            hits.add(t);
        }
        double total = hits.stream().mapToDouble(SyncEntities.TxRecord::getAmount).sum();
        var list = new ArrayList<Map<String, Object>>();
        for (var t : hits.subList(0, Math.min(limit, hits.size()))) {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", t.getId());
            row.put("date", Instant.ofEpochMilli(t.getTs()).atZone(ZONE).toLocalDate().toString());
            row.put("merchant", t.getMerchant());
            row.put("amount", t.getAmount());
            row.put("category", t.getCategory());
            if (t.getNote() != null && !t.getNote().isBlank()) row.put("note", t.getNote());
            list.add(row);
        }
        var res = new LinkedHashMap<String, Object>();
        res.put("count", hits.size());
        res.put("total", total);
        res.put("items", list);
        if (hits.size() > limit) res.put("truncated", true);
        return out(res);
    }

    private String spendingTrend(Long userId, Map<String, Object> a) throws Exception {
        int months = Math.max(1, Math.min(36, integer(a, "months", 3)));
        String category = Categories.normalize(str(a, "category"));
        var txs = liveTxs(userId);
        var rows = new ArrayList<Map<String, Object>>();
        var now = YearMonth.now();
        for (int i = months - 1; i >= 0; i--) {
            var ym = now.minusMonths(i);
            double sum = 0;
            for (var t : txs) {
                if (!"expense".equals(t.getType())) continue;
                if (!category.isBlank() && !category.equals(t.getCategory())) continue;
                if (ym.equals(YearMonth.from(Instant.ofEpochMilli(t.getTs()).atZone(ZONE)))) sum += t.getAmount();
            }
            var row = new LinkedHashMap<String, Object>();
            row.put("month", ym.toString());
            row.put("expense", sum);
            rows.add(row);
        }
        return out(Map.of("months", months, "rows", rows));
    }

    private String monthlySummary(Long userId, Map<String, Object> a) throws Exception {
        String month = str(a, "month");
        if (month.isBlank()) month = YearMonth.now().toString();
        double income = 0, expense = 0;
        var byCat = new TreeMap<String, Double>();
        for (var t : liveTxs(userId)) {
            if (!month.equals(monthOf(t.getTs()))) continue;
            if ("income".equals(t.getType())) income += t.getAmount();
            else if ("expense".equals(t.getType())) {
                expense += t.getAmount();
                byCat.merge(t.getCategory() == null ? "other" : t.getCategory(), t.getAmount(), Double::sum);
            }
        }
        var res = new LinkedHashMap<String, Object>();
        res.put("month", month);
        res.put("income", income);
        res.put("expense", expense);
        res.put("balance", income - expense);
        res.put("byCategory", byCat);
        return out(res);
    }

    private String listAccounts(Long userId) throws Exception {
        var txs = liveTxs(userId);
        var rows = new ArrayList<Map<String, Object>>();
        for (var acc : accountRepo.findByUserIdAndDeletedOrderBySortOrderAsc(userId, 0)) {
            double bal = acc.getInitialBalance();
            for (var t : txs) {
                boolean from = acc.getId().equals(t.getAccountId());
                boolean to = acc.getId().equals(t.getToAccountId());
                if (!from && !to) continue;
                if ("income".equals(t.getType()) && from) bal += t.getAmount();
                else if ("expense".equals(t.getType()) && from) bal -= t.getAmount();
                else if ("transfer".equals(t.getType())) {
                    if (from) bal -= t.getAmount() + t.getFee();
                    if (to) bal += t.getAmount();
                } else if ("adjust".equals(t.getType()) && from) bal += t.getAmount();
            }
            var row = new LinkedHashMap<String, Object>();
            row.put("id", acc.getId());
            row.put("name", acc.getName());
            row.put("type", acc.getType());
            row.put("balance", bal);
            rows.add(row);
        }
        return out(rows);
    }

    private String listBudgets(Long userId) throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        for (var b : budgetRepo.findByUserIdAndDeleted(userId, 0)) {
            var row = new LinkedHashMap<String, Object>();
            row.put("scope", b.getScope());
            row.put("category", b.getCategory());
            row.put("amount", b.getAmount());
            rows.add(row);
        }
        return out(rows);
    }

    private String listFixed(Long userId) throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        for (var f : fixedRepo.findByUserIdAndDeleted(userId, 0)) {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", f.getId());
            row.put("merchant", f.getMerchant());
            row.put("type", f.getType());
            row.put("amount", f.getAmount());
            row.put("category", f.getCategory());
            row.put("dayOfMonth", f.getDayOfMonth());
            row.put("cycle", f.getCycle());
            row.put("enabled", f.getEnabled() == 1);
            rows.add(row);
        }
        return out(rows);
    }

    // ---------------------------------------------------------------- writes

    private String addTransaction(Long userId, Map<String, Object> a) throws Exception {
        String type = str(a, "type");
        if (!type.equals("expense") && !type.equals("income")) {
            throw new IllegalArgumentException("type 只能是 expense 或 income");
        }
        double amount = dbl(a, "amount", 0);
        if (amount <= 0) throw new IllegalArgumentException("amount 必须为正数");
        String merchant = str(a, "merchant");
        if (merchant.isBlank()) throw new IllegalArgumentException("merchant 不能为空");
        String category = Categories.normalize(str(a, "category"));
        if (category.isBlank()) category = "other";
        String date = str(a, "date");
        long ts;
        if (date.isBlank()) ts = System.currentTimeMillis();
        else ts = LocalDate.parse(date).atStartOfDay(ZONE).toInstant().toEpochMilli();
        long now = System.currentTimeMillis();
        // D9：merchant/category/note 先截断到列宽内，超长输入不写失败
        merchant = cut(merchant, 60);
        category = cut(category, 30);
        var tx = SyncEntities.TxRecord.builder()
            .id("mcp" + UUID.randomUUID().toString().replace("-", ""))
            .userId(userId)
            .type(type)
            .amount(amount)
            .merchant(merchant)
            .category(category)
            .note(cut(str(a, "note"), 200))
            .ts(ts)
            .source("mcp")
            .accountId(str(a, "accountId").isBlank() ? "acc_cash" : str(a, "accountId"))
            .toAccountId("")
            .fee(0)
            .updatedAt(now)
            .deleted(0)
            .build();
        txRepo.save(tx);
        log.info("mcp add_transaction user={} id={} amount={}", userId, tx.getId(), amount);
        return out(Map.of("ok", true, "id", tx.getId()));
    }

    private String updateTransaction(Long userId, Map<String, Object> a) throws Exception {
        String id = str(a, "id");
        var tx = txRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("账单不存在：" + id));
        if (!Objects.equals(tx.getUserId(), userId)) throw new IllegalArgumentException("账单不存在：" + id);
        if (tx.getDeleted() == 1) throw new IllegalArgumentException("账单已删除：" + id);
        if (a.containsKey("category")) tx.setCategory(cut(Categories.normalize(str(a, "category")), 30));
        if (a.containsKey("merchant")) tx.setMerchant(cut(str(a, "merchant"), 60));
        if (a.containsKey("note")) tx.setNote(cut(str(a, "note"), 200));
        if (a.containsKey("amount")) {
            double v = dbl(a, "amount", tx.getAmount());
            if (v <= 0) throw new IllegalArgumentException("amount 必须为正数");
            tx.setAmount(v);
        }
        tx.setUpdatedAt(System.currentTimeMillis());
        txRepo.save(tx);
        log.info("mcp update_transaction user={} id={}", userId, id);
        return out(Map.of("ok", true, "id", id));
    }

    private String deleteTransaction(Long userId, Map<String, Object> a) throws Exception {
        String id = str(a, "id");
        var tx = txRepo.findById(id).orElseThrow(() -> new IllegalArgumentException("账单不存在：" + id));
        if (!Objects.equals(tx.getUserId(), userId)) throw new IllegalArgumentException("账单不存在：" + id);
        tx.setDeleted(1);
        tx.setUpdatedAt(System.currentTimeMillis());
        txRepo.save(tx);
        log.info("mcp delete_transaction user={} id={}", userId, id);
        return out(Map.of("ok", true, "id", id));
    }

    private String setBudget(Long userId, Map<String, Object> a) throws Exception {
        String scope = str(a, "scope");
        if (!scope.equals("total") && !scope.equals("category")) {
            throw new IllegalArgumentException("scope 只能是 total 或 category");
        }
        String category = Categories.normalize(str(a, "category"));
        if (scope.equals("category") && category.isBlank()) {
            throw new IllegalArgumentException("scope=category 时 category 必填");
        }
        String id = scope.equals("total") ? "total" : "cat_" + category;
        double amount = dbl(a, "amount", -1);
        if (amount < 0) throw new IllegalArgumentException("amount 不能为负");
        long now = System.currentTimeMillis();
        var existing = budgetRepo.findByUserIdAndId(userId, id).orElse(null);
        if (existing == null) {
            budgetRepo.save(SyncEntities.BudgetRecord.builder()
                .userId(userId).id(id).scope(scope).category(category)
                .amount(amount).updatedAt(now).deleted(0).build());
        } else {
            existing.setAmount(amount);
            existing.setDeleted(0);
            existing.setUpdatedAt(now);
            budgetRepo.save(existing);
        }
        log.info("mcp set_budget user={} id={} amount={}", userId, id, amount);
        return out(Map.of("ok", true, "id", id, "amount", amount));
    }
}
