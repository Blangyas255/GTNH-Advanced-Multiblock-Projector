package io.github.gtterminal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.IIcon;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.alignment.enumerable.Flip;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Build a visual-only composition from controller-relative coordinates, on the client
 * thread. Rotating the camera does not rotate the actual installation.
 */
@SideOnly(Side.CLIENT)
final class LayoutScene {

    final ArrayList<Blueprint.Node> nodes = new ArrayList<>();
    private final HashMap<Blueprint.Node, Source> sources = new HashMap<>();
    private final List<TemplateLibrary.Entry> all;
    PreviewMesh mesh;
    private int i, offset, sampled;
    boolean done, partial, conflict, limited;
    private final int[] in = new int[3], abc = new int[3], out = new int[3];
    private final short[] tint = new short[3];

    LayoutScene(List<TemplateLibrary.Entry> entries) {
        all = entries;
    }

    TemplateLibrary.Entry entry(int index) {
        if (index >= 0 && index < nodes.size()) {
            int id = nodes.get(index).spec.id;
            for (TemplateLibrary.Entry e : all) if (e.id == id) return e;
        }
        return null;
    }

    boolean restore(ItemStack stack) {
        int[] raw = Blueprint.layout(stack);
        for (int k = 0; k < raw.length; k += Blueprint.STRIDE) {
            Blueprint.Node n = Blueprint.Node.read(raw, k);
            if (n != null) nodes.add(n);
        }
        if (nodes.isEmpty()) return false;
        rebuild();
        return true;
    }

    private static final ModelHistory<Key, PreviewMesh> history = new ModelHistory<>(
        3,
        600000,
        Key::same,
        PreviewMesh::size,
        PreviewMesh::freeLists);
    private Key current;
    private PreviewMesh previous;
    private Key previousKey;

    static void clearCache() {
        history.clear();
    }

    PreviewMesh display() {
        return done ? mesh : previous;
    }

    private void retirePrevious() {
        if (previous != null) history.save(previousKey, previous);
        previous = null;
        previousKey = null;
    }

    private void leaveScene(Key next) {
        if (previous != null && !previousKey.sameHosts(next)) retirePrevious();
        if (mesh == null) return;
        if (done && !partial && !conflict && !limited && mesh.size() > 1 && current != null) {
            mesh.inspect(null);
            // A large single-node scene can itself be the guide mesh.
            sources.values()
                .removeIf(s -> s.mesh == mesh);
            retirePrevious();
            if (current.sameHosts(next) && mesh.size() <= 600000) {
                previousKey = current;
                previous = mesh;
            } else history.save(current, mesh);
        } else mesh.freeLists();
        mesh = null;
    }

    private static final class Key {

        final int[] layout;
        final ItemStack[] items;

        Key(LayoutScene scene) {
            layout = scene.data();
            items = new ItemStack[scene.nodes.size()];
            Minecraft mc = Minecraft.getMinecraft();
            for (int i = 0; i < items.length; i++) {
                Blueprint.Node n = scene.nodes.get(i);
                items[i] = Settings.trigger(n.configuration(mc.thePlayer.getHeldItem()), mc.thePlayer);
                Settings.forController(items[i], n.spec.example);
            }
        }

        boolean sameHosts(Key other) {
            if (other == null || layout.length != other.layout.length) return false;
            for (int k = 0; k < layout.length; k += Blueprint.STRIDE)
                if (layout[k] != other.layout[k] || layout[k + 1] != other.layout[k + 1]) return false;
            return true;
        }

        boolean same(Key other) {
            if (other == null || !java.util.Arrays.equals(layout, other.layout)) return false;
            for (int i = 0; i < items.length; i++)
                if (!ItemStack.areItemStacksEqual(items[i], other.items[i])) return false;
            return true;
        }
    }

    void rebuild() {
        Key next = new Key(this);
        if (next.same(current)) return;
        PreviewMesh hit = history.take(next);
        leaveScene(next);
        current = next;
        if (next.same(previousKey)) {
            hit = previous;
            previous = null;
            previousKey = null;
        }
        if (hit != null && hit.reusable()) {
            retirePrevious();
            mesh = hit;
            sources.clear();
            sampled = i = offset = 0;
            partial = limited = conflict = false;
            done = true;
            return;
        }
        if (hit != null) hit.freeLists();
        mesh = new PreviewMesh();
        mesh.schematic = true;
        i = offset = 0;
        partial = conflict = done = limited = false;
        sources.keySet()
            .removeIf(n -> !nodes.contains(n));
        sampled = 0;
        for (Source s : sources.values()) sampled += s.mesh == null ? 0 : s.mesh.size();
    }

    void settingsChanged() {
        sources.clear();
        rebuild();
    }

    void settingsChanged(Blueprint.Node n) {
        sources.remove(n);
        rebuild();
    }

    void close() {
        leaveScene(null);
        current = null;
        done = false;
        sources.clear();
    }

    static ExtendedFacing initial(Blueprint.Spec spec, boolean mirror) {
        if (spec.id < 0) return ExtendedFacing.DEFAULT;
        int dir = (int) Math.floor(Minecraft.getMinecraft().thePlayer.rotationYaw * 4f / 360f + .5f) & 3;
        ForgeDirection front = new ForgeDirection[] { ForgeDirection.NORTH, ForgeDirection.EAST, ForgeDirection.SOUTH,
            ForgeDirection.WEST }[dir];
        ExtendedFacing requested = ExtendedFacing.of(front)
            .with(mirror ? Flip.HORIZONTAL : Flip.NONE);
        if (spec.allowed(requested)) return requested;
        if (spec.allowed(ExtendedFacing.of(front))) return ExtendedFacing.of(front);
        for (ExtendedFacing f : ExtendedFacing.VALUES) if (spec.allowed(f)) return f;
        return ExtendedFacing.DEFAULT;
    }

    static ExtendedFacing rotate(Blueprint.Node n, int axis, int turns) {
        for (int k = 1; k <= 3; k++) {
            ExtendedFacing f = BlueprintGeometry.turn(n.facing, axis, k * turns);
            if (f != null && n.spec.allowed(f)) return f;
        }
        return null;
    }

    private static final class Source {

        TemplateLibrary.Guide guide;
        boolean partial, fromGuide;
        PreviewMesh mesh;

        Source(TemplateLibrary.Entry e, Blueprint.Node n) {
            Minecraft mc = Minecraft.getMinecraft();
            try {
                ItemStack trigger = Settings.trigger(n.configuration(mc.thePlayer.getHeldItem()), mc.thePlayer);
                Settings.forController(trigger, n.spec.example);
                mesh = e.cached(trigger);
                if (mesh == null) {
                    fromGuide = true;
                    guide = new TemplateLibrary.Guide(e, trigger);
                    mesh = guide.mesh;
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
                mesh = null;
            }
        }
    }

    private IIcon[] anchor(Blueprint.Node n) {
        IIcon[] sample = PreviewMaterial.icons(n.spec.item);
        if (sample != null) return sample;
        try {
            Block b = Block.getBlockFromItem(n.spec.item.getItem());
            IIcon main = n.spec.id < 0 ? b.getIcon(1, n.spec.item.getItemDamage()) : Blocks.diamond_block.getIcon(1, 0);
            if (main != null) return new IIcon[] { main };
        } catch (RuntimeException | LinkageError unsupported) {}
        return new IIcon[] { Blocks.iron_block.getIcon(1, 0) };
    }

    private boolean conflicts(int x, int y, int z) {
        PreviewMesh.Cell c = mesh.cell(x, y, z);
        return c != null && c.group != i;
    }

    void advance() {
        if (done || nodes.isEmpty() || mesh == null) return;
        long end = System.nanoTime() + (sampled > 32768 ? 4100000L : 2150000L);
        while (i < nodes.size() && System.nanoTime() < end) {
            Blueprint.Node n = nodes.get(i);
            Source source = sources.get(n);
            if (source == null && sampled < 300000) {
                source = new Source(entry(i), n);
                sources.put(n, source);
                if (source.mesh != null) sampled += source.mesh.size();
            }
            if (source != null && source.guide != null && !source.guide.done) {
                int before = source.mesh.size();
                source.guide.advance();
                sampled += source.mesh.size() - before;
                if (!source.guide.done) return;
                source.partial = source.guide.partial;
                source.guide = null; // Release dummy controller, world and per-piece triggers.
            }
            PreviewMesh s = source == null ? null : source.mesh;
            if (source != null && source.partial) partial = true;
            if (s == null || s.size() < 2 || !s.anchored) partial = true;
            // A single detached model in its original orientation is already a scene.
            // Avoid copying millions of cells. Never expose a shared live preview here.
            if (s != null && s.size() > 262144
                && s.anchored
                && source.fromGuide
                && nodes.size() == 1
                && n.facing == s.basis
                && n.x == s.ox
                && n.y == s.oy
                && n.z == s.oz) {
                retirePrevious();
                mesh = s;
                i++;
                done = true;
                return;
            }
            if (s != null && (s.anchored || nodes.size() == 1)) {
                while (offset < s.size() && mesh.size() < TemplateLibrary.MODEL_LIMIT) {
                    if ((offset & 255) == 0 && System.nanoTime() >= end) return;
                    PreviewMesh.Cell c = s.at(offset++);
                    in[0] = c.x - s.ox;
                    in[1] = c.y - s.oy;
                    in[2] = c.z - s.oz;
                    s.basis.getOffsetABC(in, abc);
                    n.facing.getWorldOffset(abc, out);
                    int x = n.x + out[0], y = n.y + out[1], z = n.z + out[2];
                    boolean overlap = conflicts(x, y, z);
                    conflict |= overlap;
                    int rgb = overlap ? 0xff4038 : c.rgb;
                    tint[0] = (short) (rgb >>> 16 & 255);
                    tint[1] = (short) (rgb >>> 8 & 255);
                    tint[2] = (short) (rgb & 255);
                    mesh.element = c.element instanceof java.lang.ref.WeakReference
                        ? ((java.lang.ref.WeakReference<?>) c.element).get()
                        : c.element;
                    PreviewMesh.Cell added = mesh.put(x, y, z, c.icons, tint, s.anchored ? i : -1);
                    if (added == null) {
                        partial = true;
                        continue;
                    }
                    added.sample = c.sample;
                    added.plate = c.plate;
                }
                if (offset < s.size()) {
                    partial = true;
                    limited = true;
                }
            }
            if (s == null || s.anchored || nodes.size() > 1) conflict |= conflicts(n.x, n.y, n.z);
            mesh.element = null;
            if (s == null || !s.anchored || s.size() <= 1 || limited) {
                PreviewMesh.Cell controller = mesh.put(n.x, n.y, n.z, anchor(n), null, i);
                if (controller == null) partial = true;
                else controller.sample = n.spec.item;
            }
            i++;
            offset = 0;
        }
        if (i >= nodes.size()) {
            retirePrevious();
            mesh.finish();
            done = true;
        }
    }

    boolean canBuild() {
        if (!done || nodes.isEmpty() || conflict) return false;
        for (Blueprint.Node n : nodes) {
            if (!n.spec.survival && !Minecraft.getMinecraft().thePlayer.capabilities.isCreativeMode) return false;
            if (!n.spec.allowed(n.facing)) return false;
        }
        return true;
    }

    int[] data() {
        int[] data = new int[nodes.size() * Blueprint.STRIDE];
        for (int k = 0; k < nodes.size(); k++) nodes.get(k)
            .write(data, k * Blueprint.STRIDE);
        return data;
    }

    void project(boolean arm) {
        if (done) TemplateLibrary.project(mesh, nodes.toArray(new Blueprint.Node[0]), arm);
    }
}
