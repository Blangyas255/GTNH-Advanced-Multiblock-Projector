import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Generate SpecialSource mappings for the official 1.7.10 SRG and stable-12 naming sets. */
public class Mappings {
    static BufferedReader reader(ZipFile file, String entry) throws IOException {
        return new BufferedReader(new InputStreamReader(file.getInputStream(file.getEntry(entry)), "UTF-8"));
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> names = new HashMap<>();
        try (ZipFile stable = new ZipFile("stable.zip")) {
            for (String csv : new String[] {"methods.csv", "fields.csv"}) {
                try (BufferedReader in = reader(stable, csv)) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        String[] cells = line.split(",", 3);
                        names.put(cells[0], cells[1]);
                    }
                }
            }
        }
        try (ZipFile srg = new ZipFile("srg.zip");
             InputStream in = srg.getInputStream(srg.getEntry("joined.srg"))) {
            Files.copy(in, Paths.get("joined.srg"), StandardCopyOption.REPLACE_EXISTING);
        }
        try (ZipFile srg = new ZipFile("srg.zip");
             BufferedReader in = reader(srg, "joined.srg");
             PrintWriter mcp = new PrintWriter("dev.srg", "UTF-8");
             PrintWriter prod = new PrintWriter("prod.srg", "UTF-8")) {
            String line;
            while ((line = in.readLine()) != null) {
                String[] fields = line.split(" ");
                boolean method = fields[0].equals("MD:");
                if (!method && !fields[0].equals("FD:")) {
                    if (fields[0].equals("CL:")) mcp.println(line);
                    continue;
                }
                int i = method ? 3 : 2;
                String srgName = fields[i];
                int index = srgName.lastIndexOf('/') + 1;
                String key = srgName.substring(index);
                String mcpName = srgName.substring(0, index) + names.getOrDefault(key, key);
                String desc = method ? " " + fields[4] : "";
                if (!mcpName.equals(srgName))
                    prod.println(fields[0] + " " + mcpName + desc + " " + srgName + desc);
                fields[i] = mcpName;
                mcp.println(String.join(" ", fields));
            }
        }
        try (ZipFile forge = new ZipFile("forge-dev.jar");
             InputStream in = forge.getInputStream(forge.getEntry("binaries.jar"))) {
            Files.copy(in, Paths.get("binaries.jar"), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
