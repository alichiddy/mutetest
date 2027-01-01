package a.br;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Persists tool order as stable labels and keeps newly added tools visible. */
final class ToolOrderPolicy {
    private ToolOrderPolicy() {}

    static ArrayList<Integer> orderedIndices(String[] labels, List<String> savedOrder) {
        ArrayList<Integer> result = new ArrayList<>();
        HashSet<String> added = new HashSet<>();
        if (savedOrder != null) {
            for (String value : savedOrder) {
                for (int i = 0; i < labels.length; i++) {
                    if (labels[i].equals(value) && added.add(value)) {
                        result.add(i);
                        break;
                    }
                }
            }
        }
        for (int i = 0; i < labels.length; i++) if (added.add(labels[i])) result.add(i);
        return result;
    }

    static <T> void move(List<T> values, int from, int to) {
        if (values == null || from < 0 || to < 0 || from >= values.size() || to >= values.size() || from == to) return;
        T moved = values.remove(from);
        values.add(to, moved);
    }
}
