package com.iemr.tbmja.support;

import org.slf4j.MDC;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Promise.all for blocking JDBC work. Runs suppliers on a cached daemon pool and keeps the
 * request MDC (request id, user) on worker threads. The first failure is rethrown unchanged.
 */
public final class Par {

    private static final AtomicInteger N = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "par-" + N.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    private Par() {
    }

    public static <T> CompletableFuture<T> async(Supplier<T> fn) {
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        return CompletableFuture.supplyAsync(() -> {
            Map<String, String> prev = MDC.getCopyOfContextMap();
            if (mdc != null) MDC.setContextMap(mdc);
            try {
                return fn.get();
            } finally {
                if (prev != null) MDC.setContextMap(prev);
                else MDC.clear();
            }
        }, POOL);
    }

    public static <T> T join(CompletableFuture<T> f) {
        try {
            return f.join();
        } catch (CompletionException e) {
            Throwable c = e.getCause();
            if (c instanceof RuntimeException re) throw re;
            if (c instanceof Error er) throw er;
            throw e;
        }
    }

    /** Runs all suppliers concurrently and returns results in order. */
    @SafeVarargs
    public static List<Object> all(Supplier<?>... fns) {
        List<CompletableFuture<?>> fs = new ArrayList<>();
        for (Supplier<?> fn : fns) fs.add(async(fn));
        List<Object> out = new ArrayList<>();
        RuntimeException first = null;
        for (CompletableFuture<?> f : fs) {
            try {
                out.add(join(f));
            } catch (RuntimeException e) {
                if (first == null) first = e;
                out.add(null);
            }
        }
        if (first != null) throw first;
        return out;
    }
}
