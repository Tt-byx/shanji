package com.shanji.server.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanji.server.common.ApiResponse;
import com.shanji.server.common.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/sync")
@RequiredArgsConstructor
public class PersonalSyncController {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    public record Item(String kind, String key, String payload, Long updatedAt, Integer deleted) {}
    public record Request(List<Item> items) {}
    public record Result(List<Item> items, long serverTime) {}

    // Evaluate updated_at last: MySQL evaluates assignments from left to right.
    private static final String UPSERT = """
        INSERT INTO user_personal (user_id,kind,item_key,payload,updated_at,deleted)
        VALUES (?,?,?,?,?,?)
        ON DUPLICATE KEY UPDATE
          payload=IF(VALUES(updated_at)>updated_at,VALUES(payload),payload),
          deleted=IF(VALUES(updated_at)>updated_at,VALUES(deleted),deleted),
          updated_at=GREATEST(updated_at,VALUES(updated_at))
        """;

    @PostMapping("/personal")
    @Transactional
    public ApiResponse<Result> exchange(Authentication auth, @RequestBody Request request) {
        return sync(auth, request, false);
    }

    @PostMapping("/personal/v2")
    @Transactional
    public ApiResponse<Result> exchangeV2(Authentication auth, @RequestBody Request request) {
        return sync(auth, request, true);
    }

    private static final Set<String> CLASSIC = Set.of("watch", "wish", "rating", "asset");
    private static final Set<String> EXTRA = Set.of("chapter", "trial", "pay", "note");

    private ApiResponse<Result> sync(Authentication auth, Request request, boolean extended) {
        Long user = (Long) auth.getPrincipal();
        long now = System.currentTimeMillis();
        if (request.items() == null || request.items().size() > 500)
            throw new BizException(HttpStatus.BAD_REQUEST, "每次最多同步 500 条手记");
        var keys = new HashSet<String>();
        for (Item i : request.items()) {
            if (!valid(i, now) || (!extended && !CLASSIC.contains(i.kind)) || !keys.add(i.kind + ":" + i.key))
                throw new BizException(HttpStatus.BAD_REQUEST, "手记格式无效，请检查内容和设备时间");
        }
        if (!keys.isEmpty()) {
            var args = request.items().stream().sorted(Comparator.comparing(Item::kind).thenComparing(Item::key))
                .map(i -> new Object[]{user, i.kind, i.key, i.payload, i.updatedAt, i.deleted}).toList();
            db.batchUpdate(UPSERT, args);
        }
        // This small collection has its own full read. Offline writes may predate the ledger cursor.
        var items = db.query("""
            SELECT kind,item_key,payload,updated_at,deleted FROM user_personal
            WHERE user_id=? AND (? OR kind IN ('watch','wish','rating','asset')) ORDER BY updated_at DESC,kind,item_key
            """, (rs, row) -> new Item(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getLong(4), rs.getInt(5)), user, extended);
        return ApiResponse.ok(new Result(items, System.currentTimeMillis()));
    }

    private static final Set<String> CATEGORIES = Set.of("", "dining", "transport", "shopping", "daily",
        "entertainment", "health", "education", "other");

    boolean valid(Item i, long now) {
        if (i == null || i.kind == null || (!CLASSIC.contains(i.kind) && !EXTRA.contains(i.kind))
            || i.key == null || !i.key.matches("[!-~]{1,128}") || i.payload == null || i.payload.length() > 2048
            || i.updatedAt == null || i.updatedAt <= 0 || i.updatedAt > now + 86400000L || i.deleted == null) return false;
        if (i.deleted == 1) return i.payload.isEmpty();
        if (i.deleted != 0) return false;
        if (i.kind.equals("rating")) return Set.of("-1", "0", "1").contains(i.payload);
        try {
            JsonNode data = mapper.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(i.payload);
            if (!data.isObject()) return false;
            if (EXTRA.contains(i.kind)) return validExtra(i, data);
            if (i.kind.equals("watch")) {
                String keyword = data.path("keyword").asText("");
                String category = data.path("category").asText("");
                return (!data.has("keyword") || data.get("keyword").isTextual())
                    && (!data.has("category") || data.get("category").isTextual())
                    && keyword.length() <= 100 && CATEGORIES.contains(category)
                    && (!category.isEmpty() || !keyword.isBlank());
            }
            if (data.has("name") && (!data.get("name").isTextual() || data.get("name").asText().length() > 30)) return false;
            if (i.kind.equals("asset")) return true;
            String since = data.path("since").asText();
            double price = data.path("price").asDouble();
            return i.key.matches("[A-Za-z0-9-]{1,36}") && i.key.equals(data.path("id").textValue())
                && !data.path("name").asText("").isBlank() && data.path("price").isNumber()
                && price > 0 && price < 100000000 && data.path("days").isInt()
                && Set.of(1,3,7,30).contains(data.path("days").intValue())
                && (!data.has("dropped") || data.get("dropped").isBoolean())
                && since.length() == 10 && LocalDate.parse(since).toString().equals(since);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean text(JsonNode data, String key, int max) {
        return data.path(key).isTextual() && data.get(key).textValue().length() <= max;
    }

    private static boolean date(JsonNode data, String key) {
        String day = data.path(key).textValue();
        return day != null && day.length() == 10 && LocalDate.parse(day).toString().equals(day);
    }

    private static boolean validExtra(Item item, JsonNode data) {
        if (item.kind.equals("note"))
            return text(data, "reason", 120) && text(data, "review", 120);
        if (item.kind.equals("pay")) {
            for (String key : List.of("salary", "costs", "hours", "commute"))
                if (!data.path(key).isNumber()) return false;
            double salary = data.get("salary").asDouble(), costs = data.get("costs").asDouble(),
                hours = data.get("hours").asDouble(), commute = data.get("commute").asDouble();
            return item.key.equals("monthly") && salary >= .01 && salary <= 99999999 &&
                costs >= 0 && costs < salary && hours >= .01 && commute >= 0 && hours + commute <= 744;
        }
        if (!item.key.matches("[A-Za-z0-9-]{1,36}") || !item.key.equals(data.path("id").textValue())
            || !date(data, "since")) return false;
        if (item.kind.equals("chapter"))
            return text(data, "name", 30) && !data.get("name").textValue().isBlank();
        if (!text(data, "keyword", 20) || data.get("keyword").textValue().isBlank()
            || !text(data, "related", 20) || !data.path("weekdays").isBoolean()
            || !data.path("perEntry").isBoolean() || !data.path("limit").isNumber()
            || !(data.get("limit").asDouble() >= 0 && data.get("limit").asDouble() <= 99999999)
            || !data.path("days").isInt() || !Set.of(7,14,30).contains(data.get("days").intValue())
            || !text(data, "verdict", 10) || !Set.of("", "愿意继续", "可以接受", "不太适合").contains(data.get("verdict").asText())
            || !text(data, "until", 10)) return false;
        if (data.get("until").textValue().isEmpty()) return true;
        if (!date(data, "until")) return false;
        LocalDate start = LocalDate.parse(data.get("since").textValue());
        LocalDate end = LocalDate.parse(data.get("until").textValue());
        return !end.isBefore(start) && end.isBefore(start.plusDays(data.get("days").intValue()));
    }
}
