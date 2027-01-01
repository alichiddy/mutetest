package a.br;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class ToolOrderPolicyTest {
    @Test public void savedOrderIsRetainedAndNewToolsAreAppended() {
        String[] labels = {"History", "Downloads", "Bookmarks", "Reading controls"};
        List<String> saved = Arrays.asList("Bookmarks", "History", "Removed tool");
        assertEquals(Arrays.asList(2, 0, 1, 3), ToolOrderPolicy.orderedIndices(labels, saved));
    }

    @Test public void moveKeepsEveryToolAndSupportsInvalidDrops() {
        ArrayList<String> tools = new ArrayList<>(Arrays.asList("A", "B", "C", "D"));
        ToolOrderPolicy.move(tools, 0, 2);
        assertEquals(Arrays.asList("B", "C", "A", "D"), tools);
        ToolOrderPolicy.move(tools, -1, 2);
        ToolOrderPolicy.move(tools, 1, 99);
        assertEquals(Arrays.asList("B", "C", "A", "D"), tools);
    }

    @Test public void tapStyleMovesWorkInBothDirections() {
        ArrayList<String> tools = new ArrayList<>(Arrays.asList("A", "B", "C", "D"));
        ToolOrderPolicy.move(tools, 0, 2);
        assertEquals(Arrays.asList("B", "C", "A", "D"), tools);
        ToolOrderPolicy.move(tools, 3, 1);
        assertEquals(Arrays.asList("B", "D", "C", "A"), tools);
    }
}
