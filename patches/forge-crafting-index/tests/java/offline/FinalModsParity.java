package offline;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static offline.TestSupport.*;

/** Only verify new/changed JARs after the completed full acceptance round. */
public final class FinalModsParity {
    public static void main(String[] args) throws Throwable {
        Path root = Paths.get(args[0]);
        List<Archive> archives = new ArrayList<Archive>();
        for (String name : Files.readAllLines(Paths.get(args[1]), StandardCharsets.UTF_8))
            if (!name.isEmpty()) archives.add(new Archive(root, root.resolve(name)));
        List<Object> inventory = new ArrayList<Object>();
        Map<String, Object> result = RealModsBenchmark.parity(archives, new Index(),
                new Invoker("offline.BeforeCraftingHelper"), new Invoker("offline.AfterCraftingHelper"), inventory);
        writeJson(Paths.get(args[2]), map("status", "PASS", "parity", result, "inventory", inventory));
        System.out.println("PASS final delta: " + archives.size() + " changed/new JARs; "
                + result.get("ordered_differential_cases") + " exact ordered cases; zero retained index data");
    }
}
