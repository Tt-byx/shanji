package com.shanji.server.ai;

import com.shanji.server.common.BizException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/** One generation per client request. Internal tool rounds and stream reads are never billed again. */
@Component
@Slf4j
@RequiredArgsConstructor
class GenerationMeter {
    private final Optional<PublicQuota> quota;
    private final HttpServletRequest request;

    <T> T sync(Long owner, Supplier<T> work) {
        return submit(owner, unused -> work.get());
    }

    <T> T submit(Long owner, Function<Runnable, T> work) {
        if (quota.isEmpty()) return work.apply(() -> {});
        if (owner == null) throw new BizException(HttpStatus.UNAUTHORIZED, "请先登录");
        var ledger = quota.get();
        long id = ledger.reserve(owner, request.getHeader("Idempotency-Key"));
        Runnable refund = () -> {
            try {
                ledger.refund(owner, id);
            } catch (RuntimeException ex) {
                log.error("AI quota refund failed for reservation {} ({})", id, ex.getClass().getSimpleName());
            }
        };
        try {
            return work.apply(refund);
        } catch (RuntimeException ex) {
            refund.run();
            throw ex;
        }
    }
}
