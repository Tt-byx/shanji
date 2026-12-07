package com.shanji.server.ai;

import com.shanji.server.common.Categories;
import com.shanji.server.sync.SyncEntities;
import com.shanji.server.sync.TxRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * v1.28 服务端读类工具执行器（地基 B 的服务端半边）。
 *
 * 只跑**读类**：query_tx / trend。按 userId 拉该用户云同步账本，在内存里算
 * （账本小，几百行；这样与客户端 derive 的口径一致，也避免 SQL 方言）。
 * 写类工具仍回客户端 —— 数据在本地 Room，服务端不静默写账。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiToolRunner {

    private final TxRepo txRepo;

    /** 服务端可直跑的读类工具名（与客户端 AiTools 的读类同名） */
    public static final Set<String> READ_TOOLS = Set.of("query_tx", "trend");

    public boolean canRun(String name) {
        return READ_TOOLS.contains(name);
    }

    public String run(Long userId, String name, Map<String, Object> args) {
        List<SyncEntities.TxRecord> txs = txRepo.findByUserIdAndDeletedOrderByTsDesc(userId, 0);
        return switch (name) {
            case "query_tx" -> queryTx(txs, args);
            case "trend" -> trend(txs, args);
            default -> "不支持的读工具：" + name;
        };
    }

    private static String str(Map<String, Object> a, String k) {
        Object v = a.get(k);
        return v == null ? "" : v.toString().trim();
    }

    private static String amount(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format("%.2f", v);
    }

    private static String monthOf(long ts) {
        var d = java.time.Instant.ofEpochMilli(ts)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate();
        return d.getYear() + "-" + String.format("%02d", d.getMonthValue());
    }

    private String queryTx(List<SyncEntities.TxRecord> txs, Map<String, Object> args) {
        String keyword = str(args, "keyword");
        String category = Categories.normalize(str(args, "category"));
        String month = str(args, "month");
        var hits = new ArrayList<SyncEntities.TxRecord>();
        for (var t : txs) {
            if (!"expense".equals(t.getType())) continue;
            if (!month.isBlank() && !month.equals(monthOf(t.getTs()))) continue;
            if (!category.isBlank() && !category.equals(t.getCategory())) continue;
            String m = t.getMerchant() == null ? "" : t.getMerchant();
            String n = t.getNote() == null ? "" : t.getNote();
            if (!keyword.isBlank() && !(m.contains(keyword) || n.contains(keyword))) continue;
            hits.add(t);
        }
        double total = 0;
        for (var t : hits) total += t.getAmount();
        var sb = new StringBuilder();
        sb.append("查询结果：").append(hits.size()).append(" 笔，支出合计¥").append(amount(total));
        if (!hits.isEmpty()) {
            sb.append("。明细：");
            int n = Math.min(10, hits.size());
            for (int i = 0; i < n; i++) {
                var t = hits.get(i);
                if (i > 0) sb.append("；");
                sb.append(t.getMerchant()).append("¥").append(amount(t.getAmount()))
                        .append(" id=").append(t.getId());
            }
        }
        return sb.toString();
    }

    private String trend(List<SyncEntities.TxRecord> txs, Map<String, Object> args) {
        int months = 3;
        try {
            String m = str(args, "months");
            if (!m.isBlank()) months = Integer.parseInt(m);
        } catch (Exception ignore) {
            // 兜底 3
        }
        String category = Categories.normalize(str(args, "category"));
        var now = java.time.YearMonth.now();
        var sb = new StringBuilder();
        sb.append("近").append(months).append("个月支出趋势：");
        for (int i = months - 1; i >= 0; i--) {
            var ym = now.minusMonths(i);
            double sum = 0;
            for (var t : txs) {
                if (!"expense".equals(t.getType())) continue;
                if (!category.isBlank() && !category.equals(t.getCategory())) continue;
                var tMonth = java.time.YearMonth.from(
                        java.time.Instant.ofEpochMilli(t.getTs())
                                .atZone(java.time.ZoneId.systemDefault()));
                if (ym.equals(tMonth)) sum += t.getAmount();
            }
            if (i != months - 1) sb.append("，");
            sb.append(ym).append(" ¥").append(amount(sum));
        }
        return sb.toString();
    }
}