package testsupport;
import java.io.File;
import java.util.*;
public class MockPack {
    public final Set<String> domains = new HashSet<String>();
    public final Set<String> resources = new HashSet<String>();
    public int calls;
    public File source;
    public MockPack(String domain) { domains.add(domain); }
    public Set<String> getResourceDomains() { return domains; }
    public boolean resourceExists(Location loc) { calls++; return resources.contains(loc.toString()); }
    public static final class Location {
        public final String domain, path;
        public Location(String domain, String path) { this.domain = domain; this.path = path; }
        public String getNamespace() { return domain; }
        @Override public String toString() { return domain + ":" + path; }
    }
}
