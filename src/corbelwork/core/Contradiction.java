package corbelwork.core;

/** Thrown when a domain becomes empty or a propagator proves failure. One shared instance, no stack trace. */
public final class Contradiction extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public static final Contradiction INSTANCE = new Contradiction();

    private Contradiction() {
        super("contradiction", null, false, false);
    }

    public static Contradiction fail() {
        return INSTANCE;
    }
}
