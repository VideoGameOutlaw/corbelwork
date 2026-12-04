package corbelwork;

import java.util.List;

/**
 * Planted bugs. Each one is off unless the JVM runs with {@code -Dcorbelwork.plant=<name>}. The planted-bug runner
 * runs the test suite once per name and requires it to fail every time.
 */
public final class Plant {
    /** Every planted bug, with what it breaks. */
    public static final List<String[]> ALL = List.of(
        new String[] {"scc-merge", "domain alldifferent merges the second strongly connected component into the first"},
        new String[] {"ct-wrong-word", "compact-table intersects word index[i] with mask word i instead of mask word index[i]"},
        new String[] {"luby-off-by-one", "the Luby sequence starts one term late"},
        new String[] {"ef-non-strict", "cumulative edge-finding detects Omega << i with >= where the energy test must be strict"},
        new String[] {"trail-order", "backtracking restores trail entries oldest first instead of newest first"},
        new String[] {"linear-trunc", "linear bounds divide with truncation toward zero instead of floor and ceiling"});

    private static final String ACTIVE = System.getProperty("corbelwork.plant", "");

    private Plant() {
    }

    public static boolean on(String name) {
        return ACTIVE.equals(name);
    }
}
