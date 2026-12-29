import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Verify every direct game, Forge and StructureLib reference against production descriptors, offline. */
public final class Verify {
    static final Map<String,ClassNode> classes = new HashMap<>();
    static final Set<String> errors = new LinkedHashSet<>();
    static final List<ZipFile> jars = new ArrayList<>();
    static int links, checked;

    static ClassNode read(String name) throws IOException {
        if (classes.containsKey(name)) return classes.get(name);
        for (ZipFile file : jars) {
            ZipEntry e = file.getEntry(name + ".class");
            if (e == null) continue;
            ClassNode node = new ClassNode();
            try (InputStream in = file.getInputStream(e)) {
                new ClassReader(in).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
            classes.put(name, node);
            return node;
        }
        return null;
    }

    static boolean exists(String owner, String name, String desc) throws IOException {
        if (owner == null) return false;
        ClassNode node = read(owner);
        if (node == null) return false;
        if (desc.startsWith("(")) {
            for (MethodNode m : node.methods) if (m.name.equals(name) && m.desc.equals(desc)) return true;
        } else {
            for (FieldNode f : node.fields) if (f.name.equals(name) && f.desc.equals(desc)) return true;
        }
        if (name.equals("<init>")) return false;
        if (exists(node.superName, name, desc)) return true;
        for (String iface : node.interfaces) if (exists(iface, name, desc)) return true;
        return false;
    }

    static void link(String owner, String name, String desc) throws IOException {
        if (!(owner.startsWith("net/minecraft") || owner.startsWith("cpw/mods/") ||
                owner.startsWith("com/gtnewhorizon/") || owner.startsWith("io/github/gtterminal/"))) return;
        if (name.equals("getClass") || name.equals("equals") || name.equals("ordinal") || name.equals("name")) return;
        links++;
        if (!exists(owner, name, desc)) errors.add(owner + "." + name + " " + desc);
    }

    static void override(String type, String method) throws IOException {
        ClassNode node = read("io/github/gtterminal/" + type);
        for (MethodNode m : node.methods)
            if (m.name.equals(method) && exists(node.superName, m.name, m.desc)) return;
        errors.add("Missing override: " + type + "." + method);
    }

    static Properties language(ZipFile jar, String code) throws IOException {
        Properties p = new Properties();
        ZipEntry entry = jar.getEntry("assets/gtterminal/lang/" + code + ".lang");
        try (Reader in = new InputStreamReader(jar.getInputStream(entry), "UTF-8")) { p.load(in); }
        return p;
    }

    public static void main(String[] args) throws IOException {
        for (String path : args) jars.add(new ZipFile(path));
        ZipFile mod = jars.get(0);
        for (Enumeration<? extends ZipEntry> it = mod.entries(); it.hasMoreElements();) {
            String file = it.nextElement().getName();
            if (!file.endsWith(".class")) continue;
            if (!file.startsWith("io/github/gtterminal/")) errors.add("Unexpected class: " + file);
            ClassNode c = read(file.substring(0, file.length() - 6));
            if (c.version != 52) errors.add("Not Java 8: " + file);
            checked++;
            for (MethodNode m : c.methods) {
                for (AbstractInsnNode ins : m.instructions) {
                    if (ins instanceof MethodInsnNode) {
                        MethodInsnNode call = (MethodInsnNode) ins;
                        link(call.owner, call.name, call.desc);
                    } else if (ins instanceof FieldInsnNode) {
                        FieldInsnNode f = (FieldInsnNode) ins;
                        link(f.owner, f.name, f.desc);
                    }
                }
            }
        }
        override("TerminalItem", "func_77659_a");
        override("TerminalItem", "func_77648_a");
        override("TerminalItem", "func_77624_a");
        override("TerminalItem", "onItemUseFirst");
        override("TerminalScreen", "func_146976_a");
        override("TerminalScreen", "func_73864_a");
        override("TerminalScreen", "func_73869_a");
        override("TerminalScreen", "func_146274_d");
        override("TerminalWindow", "func_146979_b");
        override("PreviewScreen","func_146976_a");
        override("PreviewScreen","func_73864_a");
        override("PreviewScreen","func_73869_a");
        override("PreviewScreen","func_146274_d");
        override("ReviewScreen","func_73864_a");
        override("ReviewScreen","func_146274_d");
        override("PlacementScreen", "func_146976_a");
        override("PlacementScreen", "func_73864_a");
        for(String obsolete:new String[]{"ToolRack","ToolDrawer","SmoothLabels","Panel$Button"})
            if(mod.getEntry("io/github/gtterminal/"+obsolete+".class")!=null)errors.add("Obsolete client component: "+obsolete);
        override("ReviewScreen", "func_146976_a");
        override("TerminalMenu", "func_75140_a");
        override("TerminalMenu", "func_75145_c");
        override("TerminalMenu", "func_75137_b");
        Properties zh = language(mod, "zh_CN"), en = language(mod, "en_US");
        if (!zh.keySet().equals(en.keySet()) || zh.size() < 60) errors.add("Incomplete language files");
        if (mod.getEntry("io/github/gtterminal/InstalledArtwork.class") == null) errors.add("Missing local resource support");
        for(String name:new String[]{"ultimate_terminal.png","ultimate_terminal.png.mcmeta","projector.png","projector.png.mcmeta"})
            if (mod.getEntry("assets/gtterminal/textures/items/"+name) != null) errors.add("Unexpected bundled item texture");
        if (mod.getEntry("mcmod.info") == null) errors.add("Missing metadata");
        for (ZipFile jar : jars) jar.close();
        if (!errors.isEmpty()) throw new AssertionError(errors);
        System.out.println("PASS: " + checked + " Java 8 classes, " + links + " symbolic links, 19 overrides, "
            + zh.size() + " translation pairs, texture and metadata");
    }
}

