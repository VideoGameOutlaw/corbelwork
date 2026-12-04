package corbelwork.test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import corbelwork.Plant;

/** Runs the test suite once per planted bug in a fresh JVM, stopping at the first failure, and requires every run to fail. */
public final class Planted {
    public static void main(String[] args) throws Exception {
        String jvm = ProcessHandle.current().info().command().orElse("java");
        String cp = System.getProperty("java.class.path");
        int missed = 0;
        for (String[] p : Plant.ALL) {
            List<String> cmd = new ArrayList<>(List.of(jvm, "-XX:+UseSerialGC", "-Xss16m", "-ea", "-Dcorbelwork.plant=" + p[0], "-Dcorbelwork.failfast=true", "-cp", cp, "corbelwork.test.Tests"));
            Process pr = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(new File(System.getProperty("java.io.tmpdir"), "corbelwork-plant.log")).start();
            int code = pr.waitFor();
            List<String> failing = new ArrayList<>();
            for (String line : java.nio.file.Files.readAllLines(new File(System.getProperty("java.io.tmpdir"), "corbelwork-plant.log").toPath())) {
                if (line.startsWith("FAIL ")) failing.add(line.substring(5));
            }
            if (code == 0) missed++;
            System.out.println((code == 0 ? "MISSED " : "caught ") + p[0] + " (" + p[1] + ")" + (failing.isEmpty() ? "" : "\n       first failing test: " + String.join("; ", failing)));
        }
        System.out.println((Plant.ALL.size() - missed) + " of " + Plant.ALL.size() + " planted bugs caught");
        System.exit(missed == 0 ? 0 : 1);
    }
}
