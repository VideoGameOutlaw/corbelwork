package corbelwork.test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A tiny test runner: {@code Tests [filter]} runs every test whose name contains the filter. With
 * {@code -Dcorbelwork.failfast=true} it stops at the first failure (the planted-bug runner uses this).
 */
public final class Tests {
    interface Body {
        void run() throws Exception;
    }

    static final Map<String, Body> ALL = new LinkedHashMap<>();

    static void test(String name, Body b) {
        if (ALL.put(name, b) != null) throw new IllegalStateException("duplicate test " + name);
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static void eq(Object expected, Object actual, String what) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(what + ": expected " + expected + " but got " + actual);
    }

    public static void main(String[] args) {
        CoreTests.register();
        PropagatorTests.register();
        OracleTests.register();
        ModelTests.register();
        TextTests.register();
        RegressionTests.register();
        TextRobustnessTests.register();
        String filter = args.length > 0 ? args[0] : "";
        List<String> failed = new ArrayList<>();
        int ran = 0;
        long t0 = System.nanoTime();
        for (Map.Entry<String, Body> e : ALL.entrySet()) {
            if (!e.getKey().contains(filter)) continue;
            ran++;
            long t1 = System.nanoTime();
            try {
                e.getValue().run();
                System.out.printf("ok   %s (%.2f s)%n", e.getKey(), (System.nanoTime() - t1) / 1e9);
            } catch (Throwable t) {
                failed.add(e.getKey());
                System.out.println("FAIL " + e.getKey() + "\n     " + t);
                if (Boolean.getBoolean("corbelwork.failfast")) break;
            }
        }
        System.out.printf("%d tests, %d failed (%.1f s)%n", ran, failed.size(), (System.nanoTime() - t0) / 1e9);
        if (ran == 0 || !failed.isEmpty()) System.exit(1);
    }
}
