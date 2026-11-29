import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingFile;

/**
 * Summarizes a Java Flight Recorder file without needing the `jfr` command line tool:
 *
 *   java scripts/JfrTop.java run.jfr [lines-per-table]
 *
 * It prints, for the CPU samples in the recording:
 *   ROLES      how the samples split between the writer, flushing, compaction, readers and everything else
 *   SELF       the method that was executing (the real hot spots), overall and for the busiest roles
 *   INCLUSIVE  methods that appear anywhere in the stack ("how much is spent in or below X")
 *
 * The role of a sample is decided from the frames in its stack: a flush runs below drainFlushes, a compaction below
 * compactOnce, and a write below applyLocked / TreasureMapDb.write.
 */
public class JfrTop {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("usage: java JfrTop.java file.jfr [lines]");
            System.exit(2);
        }
        int top = args.length > 1 ? Integer.parseInt(args[1]) : 20;
        Map<String, Integer> self = new HashMap<>();
        Map<String, Integer> incl = new HashMap<>();
        Map<String, Integer> roles = new HashMap<>();
        Map<String, Map<String, Integer>> selfByRole = new HashMap<>();
        int n = 0;

        try (RecordingFile rf = new RecordingFile(Path.of(args[0]))) {
            while (rf.hasMoreEvents()) {
                RecordedEvent e = rf.readEvent();
                if (!e.getEventType().getName().equals("jdk.ExecutionSample") || e.getStackTrace() == null) continue;
                List<RecordedFrame> frames = e.getStackTrace().getFrames();
                if (frames.isEmpty()) continue;
                n++;
                Set<String> seen = new HashSet<>();
                List<String> names = new ArrayList<>(frames.size());
                for (RecordedFrame f : frames) {
                    String name = shorten(f.getMethod().getType().getName()) + "." + f.getMethod().getName();
                    names.add(name);
                    if (seen.add(name)) incl.merge(name, 1, Integer::sum);
                }
                String role = roleOf(names);
                roles.merge(role, 1, Integer::sum);
                self.merge(names.get(0), 1, Integer::sum);
                selfByRole.computeIfAbsent(role, k -> new HashMap<>()).merge(names.get(0), 1, Integer::sum);
            }
        }
        if (n == 0) {
            System.out.println("no execution samples in the file");
            return;
        }
        System.out.printf("%d CPU samples%n%nROLES (which job was the thread doing)%n", n);
        print(roles, n, 20);
        System.out.printf("%nSELF, all samples (the method that was running)%n");
        print(self, n, top);
        for (Map.Entry<String, Integer> r : sorted(roles)) {
            if (r.getValue() * 20 < n || r.getKey().equals("other")) continue; // only roles with at least 5% of the samples
            System.out.printf("%nSELF, only %s samples (%d, %.1f%% of all)%n", r.getKey(), r.getValue(), 100.0 * r.getValue() / n);
            print(selfByRole.get(r.getKey()), r.getValue(), Math.min(top, 14));
        }
        System.out.printf("%nINCLUSIVE (anywhere in the stack)%n");
        print(incl, n, top);
    }

    private static String roleOf(List<String> names) {
        boolean flush = false, compaction = false, write = false, read = false;
        for (String s : names) {
            if (s.contains("drainFlushes") || s.contains("publishFlush")) flush = true;
            else if (s.contains("compactOnce")) compaction = true;
            else if (s.contains("applyLocked") || s.contains("TreasureMapDb.write") || s.contains("MemTable.put")) write = true;
            else if (s.contains("TreasureMapDb.get") || s.contains("readerFor") || s.contains("scanView")) read = true;
        }
        if (flush) return "flush";
        if (compaction) return "compaction";
        if (write) return "writer";
        if (read) return "reader";
        return "other";
    }

    private static String shorten(String type) {
        return type.replace("org.islandoftex.treasuremap.", "tm.").replace("kotlinx.coroutines.", "kx.");
    }

    private static List<Map.Entry<String, Integer>> sorted(Map<String, Integer> m) {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        l.sort((a, b) -> b.getValue() - a.getValue());
        return l;
    }

    private static void print(Map<String, Integer> m, int total, int limit) {
        int i = 0;
        for (Map.Entry<String, Integer> e : sorted(m)) {
            if (i++ >= limit) break;
            System.out.printf("%6.1f%%  %7d  %s%n", 100.0 * e.getValue() / total, e.getValue(), e.getKey());
        }
    }
}
