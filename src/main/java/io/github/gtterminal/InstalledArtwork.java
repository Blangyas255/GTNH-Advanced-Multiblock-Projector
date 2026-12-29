package io.github.gtterminal;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.IMetadataSerializer;
import net.minecraft.util.ResourceLocation;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Local opt-in resource bridge. No classes, pack registrations or models
 * from a newer game are loaded. Only the listed small images are exposed.
 * Neither assets nor their source archive are written to disk by this mod.
 */
@SideOnly(Side.CLIENT)
final class InstalledArtwork implements IResourcePack {

    static final String ID = "gtterminal_local";
    private static InstalledArtwork linked;
    private final Map<String, byte[]> art = new HashMap<>();
    private static final String[] widgets = { "widget/button", "widget/light_on", "widget/light_off", "widget/right",
        "widget/left", "base/background", "base/slot", "icon/io_config/cover_settings" };
    private static final Logger LOG = Logger.getLogger("gtterminal");

    private boolean read(ZipFile z, String source, String name) throws IOException {
        return read(z, "gtceu", source, name);
    }

    private boolean read(ZipFile z, String domain, String source, String name) throws IOException {
        ZipEntry entry = z.getEntry("assets/" + domain + "/textures/" + source);
        if (entry == null || entry.getSize() < 2 || entry.getSize() > 65536) return false;
        byte[] raw = new byte[(int) entry.getSize()];
        try (DataInputStream in = new DataInputStream(z.getInputStream(entry))) {
            in.readFully(raw);
            if (in.read() != -1) return false;
        }
        if (source.endsWith(".png")) {
            if (raw.length < 28) return false;
            java.nio.ByteBuffer data = java.nio.ByteBuffer.wrap(raw);
            if (data.getInt() != 0x89504e47) return false;
            int w = data.getInt(16), h = data.getInt(20);
            if (w <= 0 || h <= 0 || w > 512 || h > 512 || source.startsWith("item/") && (w != 16 || h != 32))
                return false;
        } else if (raw.length > 512) return false;
        art.put("textures/" + name, raw);
        return true;
    }

    @SuppressWarnings("unchecked")
    static void register(File config) {
        if (linked != null) return;
        try {
            File opt = new File(config, "gtterminal-gto.txt");
            if (!opt.isFile() || opt.length() > 128) return;
            String sibling = new String(Files.readAllBytes(opt.toPath()), "UTF-8").trim();
            if (!sibling.matches("[a-zA-Z0-9][a-zA-Z0-9 ._-]{0,80}") || sibling.contains("..")) return;
            File root = config.getCanonicalFile()
                .getParentFile()
                .getParentFile();
            File mods = new File(new File(root, sibling), "mods").getCanonicalFile();
            if (!mods.toPath()
                .startsWith(root.toPath())) return;
            File[] source = mods.listFiles((d, n) -> n.startsWith("gtceu-1.20.1-") && n.endsWith(".jar"));
            if (source == null || source.length != 1
                || !source[0].getCanonicalFile()
                    .getParentFile()
                    .equals(mods))
                return;
            InstalledArtwork pack = new InstalledArtwork();
            try (ZipFile z = new ZipFile(source[0])) {
                if (!pack.read(z, "item/terminal.png", "items/projector.png")
                    || !pack.read(z, "item/terminal.png.mcmeta", "items/projector.png.mcmeta")) return;
                for (String key : widgets) pack.read(z, "gui/" + key + ".png", "gui/" + key + ".png");
            }
            // Use the same rotating-arrows icon as the local high-version UI.
            // A missing/invalid optional icon must not affect the rest of the skin.
            File[] ld = mods.listFiles((d, n) -> n.startsWith("ldlib-forge-1.20.1-") && n.endsWith(".jar"));
            if (ld != null && ld.length == 1
                && ld[0].getCanonicalFile()
                    .getParentFile()
                    .equals(mods)) {
                try (ZipFile z = new ZipFile(ld[0])) {
                    pack.read(z, "ldlib", "gui/icon/rotation.png", "gui/icon/rotation.png");
                } catch (IOException | RuntimeException badIcon) {
                    LOG.fine("Using the local fallback for axis buttons.");
                }
            }
            java.lang.reflect.Field f = FMLClientHandler.class.getDeclaredField("resourcePackList");
            f.setAccessible(true);
            List<IResourcePack> resources = (List<IResourcePack>) f.get(FMLClientHandler.instance());
            if (resources == null) return;
            resources.add(pack);
            linked = pack;
            LOG.info("Using the player's installed GTCEu item and widget resources.");
        } catch (ReflectiveOperationException | IOException | RuntimeException | LinkageError unavailable) {
            LOG.fine("Using the installed GTNH skin.");
        }
    }

    static ResourceLocation gui(String path, ResourceLocation fallback) {
        String key = "textures/gui/" + path + ".png";
        return linked != null && linked.art.containsKey(key) ? new ResourceLocation(ID, key) : fallback;
    }

    static boolean available() {
        return linked != null;
    }

    public InputStream getInputStream(ResourceLocation path) {
        byte[] raw = art.get(path.getResourcePath());
        return raw == null ? null : new ByteArrayInputStream(raw);
    }

    public boolean resourceExists(ResourceLocation path) {
        return ID.equals(path.getResourceDomain()) && art.containsKey(path.getResourcePath());
    }

    public Set<String> getResourceDomains() {
        return Collections.singleton(ID);
    }

    public IMetadataSection getPackMetadata(IMetadataSerializer s, String section) {
        return null;
    }

    public BufferedImage getPackImage() {
        return null;
    }

    public String getPackName() {
        return "GT Projector · local GTCEu textures";
    }
}
