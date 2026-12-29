package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Inspect the actual element behind the clicked face. Client-only reads of StructureLib's
 * candidate API. A click sends only an existing channel and level, never a position or item.
 */
@SideOnly(Side.CLIENT)
final class ChoicePanel {

    static final class Row {

        final ItemStack stack;
        Option option;
        int level, bag;
        boolean hatch;

        Row(ItemStack s) {
            stack = s.copy();
            stack.stackSize = 1;
        }
    }

    private final PreviewScreen w;
    private final List<Row> rows = new ArrayList<>(), all = new ArrayList<>();
    private String search = "";
    private boolean typing, searchable;
    private int affected;
    private final PreviewMesh.Cell hit;
    private final PreviewData.Group group;
    private final Object machine;
    private final World world;
    private final ItemStack trigger;
    private final AutoPlaceEnvironment env;
    private int panelX, panelY, height, perPage, page;
    private int[] counts;
    private int request = -1, until;
    private boolean expanded;
    private boolean incomplete;
    private int ports;

    ChoicePanel(PreviewScreen w, PreviewData d, PreviewMesh.Cell hit, ItemStack trigger, boolean expanded) {
        this.w = w;
        this.hit = hit;
        this.expanded = expanded;
        affected = d.mesh.affected(hit);
        group = d.groups.get(hit.group);
        machine = BuildManager.resolve(w.menu.controller, w.menu.side);
        world = w.menu.controller.getWorldObj();
        this.trigger = trigger;
        Settings.forController(trigger, machine);
        env = AutoPlaceEnvironment
            .fromLegacy((test, simulate, n) -> Collections.emptyMap(), Minecraft.getMinecraft().thePlayer, msg -> {});
        if (group.stack != null) add(group.stack, null, 0, false);
        if (machine != null && !group.controller && hit.element instanceof IStructureElement) {
            try {
                inspect((IStructureElement<?>) hit.element, 0);
            } catch (RuntimeException | LinkageError problem) {
                incomplete = true;
            }
        }
        for (Row r : rows) {
            for (ItemStack s : Minecraft.getMinecraft().thePlayer.inventory.mainInventory)
                if (s != null && !s.hasTagCompound() && s.isItemEqual(r.stack)) r.bag += s.stackSize;
        }
        rows.sort((a, b) -> {
            if (a.stack.isItemEqual(group.stack) != b.stack.isItemEqual(group.stack))
                return a.stack.isItemEqual(group.stack) ? -1 : 1;
            if (a.hatch && b.hatch) return Integer.compare(b.bag, a.bag);
            return 0;
        });
        all.addAll(rows);
        searchable = rows.size() > 27;
        layout();
    }

    // Blueprint previews are not backed by a live world. Query the same candidate
    // API against the provider's registered example, never a synthetic world edit.
    private ChoicePanel(Blueprint.Node node, PreviewMesh.Cell selected) {
        w = null;
        world = null;
        hit = selected;
        machine = node.spec.example;
        ItemStack config = node.configuration(Minecraft.getMinecraft().thePlayer.getHeldItem());
        trigger = Settings.trigger(config, Minecraft.getMinecraft().thePlayer);
        Settings.forController(trigger, machine);
        env = AutoPlaceEnvironment
            .fromLegacy((test, simulate, n) -> Collections.emptyMap(), Minecraft.getMinecraft().thePlayer, msg -> {});
        group = new PreviewData.Group(0, hit.x == node.x && hit.y == node.y && hit.z == node.z, "", hit.sample);
        if (hit.sample != null) add(hit.sample, null, 0, false);
        if (machine != null && !group.controller && hit.element instanceof IStructureElement) {
            try {
                inspect((IStructureElement<?>) hit.element, 0);
            } catch (RuntimeException | LinkageError unsupported) {
                incomplete = true;
            }
        }
    }

    static List<Row> template(Blueprint.Node node, PreviewMesh.Cell c) {
        try {
            return new ChoicePanel(node, c).rows;
        } catch (RuntimeException | LinkageError unsupported) {
            return Collections.emptyList();
        }
    }

    boolean editable() {
        if (ports > 0) return true;
        for (Row r : all) if (r.option != null) return true;
        return false;
    }

    private void add(ItemStack stack, Option opt, int n, boolean port) {
        stack = Ingredient.cost(stack);
        if (stack == null) return;
        for (Row row : rows) if (row.stack.isItemEqual(stack)) {
            if (opt != null && row.option == null) {
                row.option = opt;
                row.level = n;
            }
            if (port && !row.hatch) {
                row.hatch = true;
                ports++;
            }
            return;
        }
        if (rows.size() >= 1024) {
            incomplete = true;
            return;
        }
        Row r = new Row(stack);
        r.option = opt;
        r.level = n;
        r.hatch = port;
        if (port) ports++;
        rows.add(r);
    }

    @SuppressWarnings("unchecked")
    private IStructureElement.BlocksToPlace options(IStructureElement<?> e, ItemStack sample) {
        return ((IStructureElement<Object>) e).getBlocksToPlace(
            machine instanceof MagicStructure ? (w == null ? ((MagicStructure) machine).context() : w.menu.controller)
                : machine,
            world,
            hit.x,
            hit.y,
            hit.z,
            sample,
            env);
    }

    private Option channel(IStructureElement<?> e) {
        if (group.stack == null) return null;
        Block b = Block.getBlockFromItem(group.stack.getItem());
        String name = machine.getClass()
            .getName();
        Option o = StructureMaterials.mappedTier(name, e, b, group.stack.getItemDamage());
        if (o != null) return o;
        if (b != null) {
            String type = b.getClass()
                .getName();
            if (type.equals("gregtech.common.blocks.BlockCasings5")) return Option.COIL;
            if (type.startsWith("bartworks.common.blocks.BWBlocksGlass")) return Option.GLASS;
        }
        return null;
    }

    private void inspect(IStructureElement<?> e, int depth) {
        if (depth > 5 || e == null) return;
        if (e instanceof IStructureElementChain) {
            for (IStructureElement<?> child : ((IStructureElementChain<?>) e).fallbacks()) try {
                inspect(child, depth + 1);
            } catch (RuntimeException | LinkageError unsupported) {
                incomplete = true;
            }
            return;
        }
        boolean hatch = e.getClass()
            .getName()
            .startsWith("gregtech.api.util.HatchElementBuilder$");
        ItemStack sample = trigger.copy();
        if (hatch) Settings.set(sample, Option.HATCH, 1);
        IStructureElement.BlocksToPlace choices = options(e, sample);
        if (choices != null) {
            if (choices.getStacks() != null) {
                int i = 0;
                for (ItemStack stack : choices.getStacks()) {
                    if (++i > 256) {
                        incomplete = true;
                        break;
                    }
                    add(stack, null, 0, hatch);
                }
            }
            if (hatch && choices.getPredicate() != null) ports(choices.getPredicate());
        }
        if (hatch) return;
        Option opt = channel(e);
        if (opt != null) variants(e, opt);
        else if (StructureMaterials.STAR.equals(
            machine.getClass()
                .getName())) {
                    for (Option field : new Option[] { Option.DILATION, Option.STABILISATION, Option.COMPRESSION }) {
                        ItemStack base = StructureMaterials.example(field, 1, StructureMaterials.STAR);
                        if (base != null && base.isItemEqual(group.stack)) {
                            variants(e, field);
                            break;
                        }
                    }
                }
    }

    private void variants(IStructureElement<?> e, Option opt) {
        String owner = machine.getClass()
            .getName();
        int max = opt == Option.CASING ? StructureMaterials.casingLevels(owner) : Math.min(16, opt.max);
        if (StructureMaterials.spaceField(opt) && !StructureMaterials.STAR.equals(owner)) max = 9;
        for (int n = 1; n <= max; n++) {
            ItemStack variant = trigger.copy();
            Settings.set(variant, opt, n);
            IStructureElement.BlocksToPlace allowed = options(e, variant);
            if (allowed == null || allowed.getStacks() == null) continue;
            for (ItemStack s : allowed.getStacks()) {
                if (s == null || s.hasTagCompound() || !(s.getItem() instanceof ItemBlock)) continue;
                ItemStack typical = StructureMaterials.example(opt, n, owner);
                if (opt == Option.GLASS || typical != null && typical.isItemEqual(s)) {
                    add(s, opt, n, false);
                    break;
                }
            }
        }
    }

    private void ports(Predicate<ItemStack> test) {
        try {
            Class<?> gt = Class.forName("gregtech.api.GregTechAPI");
            Object[] registry = (Object[]) gt.getField("METATILEENTITIES")
                .get(null);
            Block machines = (Block) gt.getField("sBlockMachines")
                .get(null);
            if (machines == null) return;
            for (int id = 1; id < registry.length && id < 32767; id++) {
                if (registry[id] == null) continue;
                ItemStack s = new ItemStack(machines, 1, id);
                if (test.test(s)) add(s, null, 0, true);
                if (rows.size() >= 1024) {
                    incomplete = true;
                    break;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            incomplete = true;
        }
    }

    private void layout() {
        int old = perPage;
        perPage = Math.max(9, Math.min(54, 9 * ((w.height - 93) / 18)));
        if (old > 0 && old != perPage) {
            refresh();
            page = 0;
        }
        height = (searchable ? 88 : 71) + 18 * Math.min(perPage / 9, Math.max(1, (rows.size() + 8) / 9));
        panelX = !expanded ? Math.max(4, w.width - 193) : TerminalLayout.variantsX(w.width);
        panelY = Math.max(3, Math.min(w.height - height - 3, expanded ? w.dialogTop() : 31));
    }

    private int pages() {
        return Math.max(1, (rows.size() + perPage - 1) / perPage);
    }

    private void refresh() {
        request = -1;
        counts = null;
        until = 0;
    }

    private void query() {
        if (!w.menu.linked || w.value(Option.SOURCE) == 0 || rows.isEmpty() || w.stockPending()) return;
        int now = Minecraft.getMinecraft().thePlayer.ticksExisted;
        if (request == -1 || now >= until) {
            int[] ids = new int[Math.min(rows.size() - page * perPage, perPage)];
            for (int i = 0; i < ids.length; i++) {
                ItemStack s = rows.get(i + page * perPage).stack;
                ids[i] = (Item.getIdFromItem(s.getItem()) << 16) | s.getItemDamage();
            }
            request = StockView.ask(w.menu.windowId, ids);
            until = now + 46;
        }
        int[] response = StockView.response(w.menu.windowId, request);
        if (response != null) counts = response;
    }

    private int remote(int i) {
        int raw = counts == null || counts.length <= i ? -1 : counts[i];
        return raw < 0 ? -1 : raw & ~StockView.CRAFT;
    }

    void draw() {
        layout();
        query();
        int x = panelX, y = panelY;
        TerminalWindow.card(x, y, 178, height);
        w.key(x + 159, y + 5, 14, 14, "×");
        w.left(tr("ui.options", rows.size()), x + 6, y + 5, 151, 14, TerminalWindow.INK);
        String p = (hit.x - w.menu.x) + ", " + (hit.y - w.menu.y) + ", " + (hit.z - w.menu.z);
        w.left(group.name, x + 5, y + 20, 95, 13, Panel.BLUE);
        w.fitted("Δ " + p, x + 101, y + 22, 70, TerminalWindow.GREY);
        if (searchable) {
            TerminalWindow.fill(x + 8, y + 34, 162, 14, 0x464646);
            TerminalWindow.outline(x + 8, y + 34, 162, 14, typing ? 0xffbb34 : 0x171717);
            w.fieldText(
                search.isEmpty() && !typing ? tr("ui.searchPart") : search + (typing ? "_" : ""),
                x + 8,
                y + 34,
                162,
                14,
                search.isEmpty() && !typing ? 0xaaaaaa : 0xffffff);
        }
        int base = searchable ? 51 : 34;
        TerminalWindow.inset(x + 5, y + base, 168, height - 33 - base);
        int ox = x + 8, oy = y + base + 2;
        for (int i = 0; i < perPage && i + page * perPage < rows.size(); i++) {
            Row entry = rows.get(i + page * perPage);
            int a = ox + i % 9 * 18, b = oy + i / 9 * 18;
            boolean preference = entry.hatch && entry.stack.getItemDamage() == w.menu.preferred;
            boolean current = entry.stack.isItemEqual(group.stack) || preference;
            w.slot(entry.stack, a, b, 1, current);
            if (preference) TerminalWindow.outline(a, b, 18, 18, 0xf9bd17);
            int remote = remote(i);
            if (entry.bag > 0 || remote > 0) TerminalWindow.fill(a + 2, b + 14, 4, 2, 0x59ee38);
            if (w.at(a, b, 18, 18)) {
                w.note(entry.stack.getDisplayName());
                w.note(
                    remote >= 0 ? tr("ui.mestock", entry.bag, remote >= StockView.CAP ? "1M+" : String.valueOf(remote))
                        : tr("ui.backpack", entry.bag));
                if (remote >= 0 && (counts[i] & StockView.CRAFT) != 0) w.note(tr("ui.craftable"));
                if (entry.option != null) {
                    boolean chip = machine != null && PreparedStructure.CHIP.equals(
                        machine.getClass()
                            .getName());
                    String name = chip && entry.option == Option.CASING ? "ui.chipScreen"
                        : chip && entry.option == Option.HEIGHT ? "ui.glassA"
                            : chip && entry.option == Option.LENGTH ? "ui.glassB" : "label." + entry.option.key;
                    w.note(tr(name) + "  " + tr("ui.tierLevel", entry.level));
                    w.note(tr("ui.groupChange", affected));
                } else w.note(tr(entry.hatch ? "ui.portOption" : current ? "ui.fixedOption" : "ui.alternative"));
                if (preference) w.note(tr("ui.portPreferred"));
                w.note(tr("ui.recipeHint"));
            }
        }
        if (rows.isEmpty())
            w.center(tr(searchable ? "ui.noMatches" : "ui.noCandidates"), x + 7, oy + 5, 164, TerminalWindow.GREY);
        int bottom = y + height;
        boolean variants = false;
        for (Row r : rows) if (r.option != null) {
            variants = true;
            break;
        }
        String detail = ports > 0 ? tr("ui.portVariants", ports)
            : variants ? tr("ui.swapCount", affected) : tr(incomplete ? "ui.unknownOption" : "ui.fixedOption");
        w.left(detail, x + 5, bottom - 32, 168, 12, TerminalWindow.GREY);
        if (w.at(x + 7, bottom - 32, 164, 11)) w.note(detail);
        if (ports > 0) {
            w.toggle(x + 7, bottom - 16, w.value(Option.HATCH) == 1);
            w.left(tr("ui.enablePorts"), x + 35, bottom - 18, 63, 14, TerminalWindow.INK);
            if (w.at(x + 6, bottom - 18, 88, 14)) w.note(tr("ui.portOption"));
        } else w.key(x + 6, bottom - 19, 85, 14, tr("ui.pick"));
        w.arrow(x + 102, bottom - 19, -1);
        w.arrow(x + 157, bottom - 19, 1);
        w.center((page + 1) + "/" + pages(), x + 117, bottom - 16, 39, TerminalWindow.INK);
        TerminalWindow.grip(x + 176, bottom - 1);
    }

    boolean inside(int x, int y) {
        return x >= panelX && x < panelX + 178 && y >= panelY && y < panelY + height;
    }

    void turn(int dir) {
        page = (page + dir + pages()) % pages();
        refresh();
    }

    private void find() {
        rows.clear();
        String q = search.toLowerCase(java.util.Locale.ROOT)
            .replace(" ", "");
        for (Row r : all) {
            String name = r.stack.getDisplayName()
                .toLowerCase(java.util.Locale.ROOT)
                .replace(" ", "");
            if (name.contains(q) || String.valueOf(r.stack.getItemDamage())
                .equals(q)) rows.add(r);
        }
        page = 0;
        refresh();
    }

    boolean type(char c, int key) {
        if (!typing) return false;
        if (key == org.lwjgl.input.Keyboard.KEY_ESCAPE || key == org.lwjgl.input.Keyboard.KEY_RETURN) {
            typing = false;
            return true;
        }
        if (key == org.lwjgl.input.Keyboard.KEY_BACK && !search.isEmpty())
            search = search.substring(0, search.length() - 1);
        else if (c >= 32 && c != 127 && search.length() < 30) search += c;
        find();
        return true;
    }

    boolean click(int x, int y, int button) {
        if (!inside(x, y)) return false;
        int a = x - panelX, b = y - panelY;
        if (a >= 157 && b < 21) return false;
        typing = searchable && a >= 5 && a < 173 && b >= 34 && b < 48;
        if (typing) {
            if (button == 1) {
                search = "";
                find();
            }
            return true;
        }
        if (b >= height - 21) {
            if (a < 98) {
                if (ports > 0) w.send(Option.HATCH.ordinal() * 5 + 2);
                else w.tierList();
                return false;
            }
            if (a < 117) turn(-1);
            if (a >= 157) turn(1);
            return true;
        }
        int start = searchable ? 53 : 36;
        if (a >= 8 && a < 170 && b >= start && b < height - 35) {
            int j = page * perPage + (a - 8) / 18 + (b - start) / 18 * 9;
            if (j < rows.size()) {
                Row r = rows.get(j);
                if (button == 1 || button == 2) {
                    NeiPanels.recipe(r.stack, button == 1);
                    return true;
                }
                if (r.option != null) {
                    w.choose(r.option, r.level);
                    return false;
                }
                if (r.hatch) {
                    int id = r.stack.getItemDamage();
                    if (Settings.port(id) != null) {
                        if (id == w.menu.preferred) id = 0;
                        int base = TierChoice.BASE;
                        w.send(TerminalMenu.PORT);
                        w.send(TierChoice.APPLY + id / base / base);
                        w.send(TierChoice.APPLY + id / base % base);
                        w.send(TierChoice.APPLY + id % base);
                    } else if (w.value(Option.HATCH) == 0) w.send(Option.HATCH.ordinal() * 5 + 2);
                }
            }
        }
        return true;
    }
}
