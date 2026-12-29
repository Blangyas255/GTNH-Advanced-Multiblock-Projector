package io.github.gtterminal;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ICrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import com.gtnewhorizon.structurelib.StructureLib;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;

import cpw.mods.fml.common.network.internal.FMLNetworkHandler;

/** Only tiny button IDs cross the network. The server owns all NBT changes. */
final class TerminalMenu extends Container {

    static final int LAYOUT = 30, PREVIEW = 10, BUILD = 83, GRADE = 84, DISMANTLE = 85, MIRROR = 86;
    static final int LESS = 87, MORE = 88, REVIEW = 20, CONFIRM = 89, CONFIRM_PORTS = 90;
    static final int MODE = 96, UNLINK = 101;
    static final int AUTO = 102, DEFAULTS = 103, READ_PLAN = 104, FORGET = 128, KEEP_FACING = 152;
    final boolean review, layout;
    private final ItemStack draft;
    boolean automatic, planned;
    static final int PORT = 170;
    int preferred;
    private int portStep, portCode;
    private final TierChoice choice = new TierChoice();
    private StockView stock;
    private CraftOrders orders;
    PlacementPrompt prompt;

    MaterialBook orderBook(EntityPlayerMP p) {
        if (prompt != null) return prompt.orderBook(this, p);
        PreparedStructure result = orderPlan(p);
        return result == null ? null : result.book;
    }

    PreparedStructure orderPlan(EntityPlayerMP p) {
        if (review || side < 0
            || controller == null
            || draft == null
            || !linked
            || p.openContainer != this
            || p.capabilities.isCreativeMode
            || !p.capabilities.allowEdit
            || !canInteractWith(p)
            || Settings.read(draft, Option.MODE) != 0
            || Settings.read(draft, Option.SOURCE) != 1
            || Settings.read(p.getHeldItem(), Option.SOURCE) != 1
            || !BoundNetwork.linked(p.getHeldItem())
            || !p.worldObj.canMineBlock(p, x, y, z)
            || !p.canPlayerEdit(x, y, z, side, p.getHeldItem())
            || prepared == null
            || !prepared.usable()) return null;
        if (controller instanceof net.minecraft.inventory.IInventory
            && !((net.minecraft.inventory.IInventory) controller).isUseableByPlayer(p)) return null;
        IConstructable target = BuildManager.resolve(controller, side);
        if (target == null) return null;
        ItemStack trigger = Settings.trigger(draft, p);
        Settings.forController(trigger, target);
        if (Settings.flip(trigger) != null && target instanceof com.gtnewhorizon.structurelib.alignment.IAlignment
            && ((com.gtnewhorizon.structurelib.alignment.IAlignment) target).getFlip() != Settings.flip(trigger))
            return null;
        return prepared.matches(p, controller, target, trigger) ? prepared : null;
    }

    private PreparedStructure prepared;
    private int status;

    private void preload(EntityPlayerMP p) {
        if (draft == null || Settings.read(draft, Option.MODE) != 0 || !canInteractWith(p)) return;
        if (prepared == null) {
            IConstructable machine = BuildManager.resolve(controller, side);
            if (!PreparedStructure.supported(machine)) return;
            ItemStack trigger = Settings.trigger(draft, p);
            Settings.forController(trigger, machine);
            prepared = AdvancedTerminal.BUILDS.idlePlan.take(p, controller, machine, trigger);
            if (prepared == null) prepared = new PreparedStructure(p, controller, machine, trigger);
        }
        AdvancedTerminal.BUILDS.prepareMenu(prepared);
        int next = prepared.status();
        if (next != status) {
            status = next;
            for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, 32, status);
        }
    }

    int status() {
        return status;
    }

    void progress(int id, int value) {
        for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, id, value);
    }

    @Override
    public void detectAndSendChanges() {
        super.detectAndSendChanges();
        if (prompt != null) {
            if (prompt.order && owner instanceof EntityPlayerMP) {
                if (orders == null) orders = new CraftOrders();
                orders.tick(this, (EntityPlayerMP) owner);
            }
            return;
        }
        if (!review && side < 0 && owner instanceof EntityPlayerMP) Blueprint.update(this, (EntityPlayerMP) owner);
        if (!review && side >= 0 && owner instanceof EntityPlayerMP) {
            if (linked) {
                if (stock == null) stock = new StockView();
                stock.update(this, (EntityPlayerMP) owner);
            }
            preload((EntityPlayerMP) owner);
            if (linked) {
                if (orders == null) orders = new CraftOrders();
                orders.tick(this, (EntityPlayerMP) owner);
            }
        }
    }

    boolean linked;
    int count, shared, destination, operation, types, normalTypes, ports, unsafe;
    final int[] details = new int[64 * 6], retained = new int[6];
    boolean received;
    final boolean ultimate;
    int mirror;
    final int x, y, z, side;
    TileEntity controller;

    // On the server the original tile identity is never rebound. A client may
    // receive a GT tile's type and facing after the window-open packet.
    boolean clientHostReady() {
        if (!owner.worldObj.isRemote || side < 0 || (!layout && controller != null)) return true;
        if (!owner.worldObj.blockExists(x, y, z)) return false;
        TileEntity current = owner.worldObj.getTileEntity(x, y, z);
        if (current == null || current.isInvalid() || BuildManager.resolve(current, side) == null) return false;
        controller = current;
        return true;
    }

    final int[] values = new int[Option.ALL.length];
    private final int slot;
    private final EntityPlayer owner;

    TerminalMenu(EntityPlayer player, int slot) {
        this(player, slot, 0, 0, 0, -1);
    }

    TerminalMenu(EntityPlayer player, int slot, int x, int y, int z, int side) {
        this(player, slot, x, y, z, side, false);
    }

    TerminalMenu(EntityPlayer player, int slot, int x, int y, int z, int side, boolean review) {
        this(player, slot, x, y, z, side, review, false);
    }

    TerminalMenu(EntityPlayer player, int slot, int x, int y, int z, int side, boolean review, boolean layout) {
        this.review = review;
        this.layout = layout;
        owner = player;
        ultimate = Settings.ultimate(player.getHeldItem());
        mirror = Settings.mirror(player.getHeldItem());
        linked = BoundNetwork.linked(player.getHeldItem());
        this.slot = slot;
        this.x = x;
        this.y = y;
        this.z = z;
        this.side = side;
        controller = side < 0 ? null : player.worldObj.getTileEntity(x, y, z);
        ItemStack hand = player.getHeldItem();
        IConstructable machine = side >= 0 && !review ? BuildManager.resolve(controller, side) : null;
        planned = Plans.index(hand, controller, machine) >= 0;
        automatic = Plans.automatic(hand);
        draft = machine == null ? null : Plans.working(hand, controller, machine);
        if (layout && draft != null) {
            if (planned) Plans.load(draft, Plans.index(hand, controller, machine));
            Settings.set(draft, Option.MODE, 0);
            Settings.set(draft, Option.HATCH, Settings.read(hand, Option.HATCH));
            if (player instanceof EntityPlayerMP)
                Blueprint.settings((EntityPlayerMP) player, controller, machine, draft);
            Settings.setMirror(draft, 0); // The world controller already has the exact layout orientation.
        }
        if (draft != null) mirror = Settings.mirror(draft);
        // Take ownership before the open-container check can retire a speculative job.
        if (player instanceof EntityPlayerMP && draft != null
            && Settings.read(draft, Option.MODE) == 0
            && PreparedStructure.supported(machine)) {
            EntityPlayerMP mp = (EntityPlayerMP) player;
            ItemStack trigger = Settings.trigger(draft, mp);
            Settings.forController(trigger, machine);
            prepared = AdvancedTerminal.BUILDS.idlePlan.take(mp, controller, machine, trigger);
        }
        preferred = Settings.preferred(draft == null ? hand : draft);
        if (review && player instanceof EntityPlayerMP) {
            int[] info = UltimateWork.review((EntityPlayerMP) player, controller);
            if (info != null) {
                count = info[0];
                shared = info[1];
                destination = info[2];
                operation = info[3];
                types = info[4];
                ports = info[5];
                unsafe = info[6];
                normalTypes = info[7];
                System.arraycopy(info, 8, details, 0, types * 6);
                System.arraycopy(info, 8 + 64 * 6, retained, 0, 6);
                received = true;
            }
        }
        for (Option o : Option.ALL) values[o.ordinal()] = Settings.read(draft == null ? hand : draft, o);
    }

    @Override
    public void addCraftingToCrafters(ICrafting c) {
        super.addCraftingToCrafters(c);
        if (prompt != null) {
            prompt.sync(this, c);
            return;
        }
        if (!review) {
            c.sendProgressBarUpdate(this, 33, preferred);
            c.sendProgressBarUpdate(this, 31, (automatic ? 1 : 0) + (planned ? 2 : 0));
            c.sendProgressBarUpdate(this, values.length, mirror);
            for (Option o : Option.ALL) c.sendProgressBarUpdate(this, o.ordinal(), values[o.ordinal()]);
        }
        if (review && received) {
            c.sendProgressBarUpdate(this, 40, count & 65535);
            c.sendProgressBarUpdate(this, 41, count >>> 16);
            c.sendProgressBarUpdate(this, 42, shared & 65535);
            c.sendProgressBarUpdate(this, 43, shared >>> 16);
            c.sendProgressBarUpdate(this, 45, operation);
            c.sendProgressBarUpdate(this, 46, types);
            c.sendProgressBarUpdate(this, 47, Math.min(65535, ports));
            c.sendProgressBarUpdate(this, 48, Math.min(65535, unsafe));
            c.sendProgressBarUpdate(this, 49, normalTypes);
            for (int i = 0; i < types * 6; i++) {
                int v = i % 6 == 5 ? details[i - 1] >>> 16 : details[i] & 65535;
                c.sendProgressBarUpdate(this, i + 50, v);
            }
            if (retained[0] != 0) for (int i = 0; i < 6; i++) c.sendProgressBarUpdate(this, 34 + i, retained[i]);
            c.sendProgressBarUpdate(this, 44, destination);
        }
    }

    @Override
    public void onContainerClosed(EntityPlayer p) {
        super.onContainerClosed(p);
        if (orders != null) orders.stop();
        if (prompt != null && p instanceof EntityPlayerMP) prompt.close((EntityPlayerMP) p, this);
        if (prepared != null) {
            prepared.discard();
            prepared = null;
        }
        if (review && p instanceof EntityPlayerMP) UltimateWork.dismiss((EntityPlayerMP) p, this);
        if (layout && p instanceof EntityPlayerMP) Blueprint.dismissed((EntityPlayerMP) p, this);
    }

    static boolean validHand(EntityPlayer p, int slot) {
        return slot >= 0 && slot < 9
            && p.inventory.currentItem == slot
            && p.getHeldItem() != null
            && (p.getHeldItem()
                .getItem() == AdvancedTerminal.item || Settings.ultimate(p.getHeldItem()))
            && p.isEntityAlive();
    }

    @Override
    public boolean canInteractWith(EntityPlayer p) {
        if (prompt != null && p instanceof EntityPlayerMP && !prompt.valid((EntityPlayerMP) p, this)) return false;
        return owner == p && validHand(p, slot)
            && Settings.ultimate(p.getHeldItem()) == ultimate
            && (side < 0 || (controller != null && !controller.isInvalid()
                && controller.getWorldObj() == p.worldObj
                && p.getDistanceSq(x + .5, y + .5, z + .5) <= 64
                && p.worldObj.blockExists(x, y, z)
                && p.worldObj.getTileEntity(x, y, z) == controller));
    }

    @Override
    public ItemStack slotClick(int slot, int button, int action, EntityPlayer p) {
        return null;
    }

    @Override
    public ItemStack transferStackInSlot(EntityPlayer p, int slot) {
        return null;
    }

    @Override
    public boolean enchantItem(EntityPlayer player, int button) {
        // C11PacketEnchantItem reads the button as a signed byte on 1.7.10.
        if (button < 0 && button >= -128) button &= 255;
        if (!(player instanceof EntityPlayerMP) || player.openContainer != this || !canInteractWith(player))
            return false;
        if (prompt != null) return prompt.press((EntityPlayerMP) player, this, button);
        if (review) return (button == CONFIRM || button == CONFIRM_PORTS) && received
            && UltimateWork.confirm((EntityPlayerMP) player, this, button == CONFIRM_PORTS);
        ItemStack hand = player.getHeldItem();
        ItemStack item = draft != null ? draft : hand;
        if (button < TierChoice.PICK) choice.clear();
        if (button < TierChoice.APPLY) portStep = 0;
        if (button == BUILD && side >= 0) {
            // The original server-side interaction owns the location. Never accept client coordinates.
            IConstructable target = BuildManager.resolve(controller, side);
            if (target == null) return false;
            EntityPlayerMP mp = (EntityPlayerMP) player;
            if (draft == null) return false;
            Plans.store(hand, item, controller, target);
            if (Settings.read(hand, Option.MODE) >= 2) Settings.set(hand, Option.MODE, 0);
            player.inventory.markDirty();
            if (layout) Blueprint.accepted(mp, this, hand, Settings.read(item, Option.MODE));
            PreparedStructure snapshot = prepared;
            prepared = null;
            mp.closeScreen();
            player.inventoryContainer.detectAndSendChanges();
            return AdvancedTerminal.BUILDS.execute(mp, hand, controller, side, target, item, snapshot, layout);
        }
        if (button == Option.CHANNELS) {
            FMLNetworkHandler.openGui(player, StructureLib.instance(), 0, player.worldObj, slot, 0, 0);
            return true;
        }
        if (button == PORT && draft != null) {
            choice.clear();
            portCode = 0;
            portStep = 3;
            return true;
        } else if (portStep > 0 && button >= TierChoice.APPLY && button <= 255) {
            portCode = portCode * TierChoice.BASE + button - TierChoice.APPLY;
            if (--portStep > 0) return true;
            if (portCode != 0 && Settings.port(portCode) == null) return false;
            Settings.prefer(item, portCode);
            if (portCode > 0) Settings.set(item, Option.HATCH, 1);
        } else if (button >= TierChoice.PICK) {
            if (!choice.accept(button, ultimate)) return false;
            if (choice.option == null) return true;
            Settings.set(item, choice.option, choice.value);
            choice.clear();
        } else if (button == AUTO && draft == null) {
            automatic = !automatic;
            Plans.automatic(hand, automatic);
            for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, 31, automatic ? 1 : 0);
        } else if (button == DEFAULTS && draft != null) {
            for (Option o : Option.ALL)
                if (o.numeric() || o == Option.HATCH) Settings.set(item, o, Settings.read(hand, o));
            Settings.setMirror(item, Settings.mirror(hand));
            Settings.prefer(item, Settings.preferred(hand));
        } else if (draft == null && button >= READ_PLAN && button < READ_PLAN + Plans.LIMIT) {
            if (!Plans.load(item, button - READ_PLAN)) return false;
            Settings.set(item, Option.MODE, 0);
        } else if (draft == null && button >= FORGET && button < FORGET + Plans.LIMIT) {
            Plans.forget(item, button - FORGET);
        } else if (button >= MODE && button < MODE + 5) {
            Settings.set(item, Option.MODE, button - MODE);
        } else if (button == UNLINK && draft == null && BoundNetwork.linked(item)) {
            item.getTagCompound()
                .removeTag("gtterminal.bound");
        } else if (button == Option.RESET) {
            for (Option o : Option.ALL) Settings.set(item, o, o.min);
            Settings.setMirror(item, 0);
            Settings.prefer(item, 0);
        } else if (ultimate && (button == LESS || button == MORE)) {
            Settings.set(item, Option.MASTER, Settings.read(item, Option.MASTER) + (button == LESS ? -64 : 64));
        } else if (ultimate && (button == MIRROR || button == KEEP_FACING)) {
            Settings.setMirror(item, button == KEEP_FACING ? 0 : (mirror == 1 ? 2 : 1));
        } else if (ultimate && (button == GRADE || button == DISMANTLE)) {
            int mode = button == GRADE ? 3 : 4;
            Settings.set(item, Option.MODE, Settings.read(item, Option.MODE) == mode ? 0 : mode);
        } else {
            if (button < 0 || button >= Math.min(Option.RESET, Option.ALL.length * 5)) return false;
            Option o = Option.ALL[button / 5];
            Settings.set(item, o, o.change(Settings.read(item, o), button % 5, ultimate));
        }
        if (orders != null) orders.stop();
        if (prepared != null) {
            prepared.discard();
            prepared = null;
            status = 0;
            for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, 32, 0);
        }
        if (draft != null && (button == Option.SOURCE.ordinal() * 5 + 2 || button == Option.RESET))
            Settings.set(hand, Option.SOURCE, Settings.read(item, Option.SOURCE));
        player.inventory.markDirty();
        player.inventoryContainer.detectAndSendChanges();
        if (linked != BoundNetwork.linked(item)) {
            linked = BoundNetwork.linked(item);
            for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, 30, linked ? 8 : 0);
        }
        if (preferred != Settings.preferred(item)) {
            preferred = Settings.preferred(item);
            for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, 33, preferred);
        }
        if (mirror != Settings.mirror(item)) {
            mirror = Settings.mirror(item);
            for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, values.length, mirror);
        }
        for (Option o : Option.ALL) {
            int value = Settings.read(item, o);
            if (value == values[o.ordinal()]) continue;
            values[o.ordinal()] = value;
            for (Object listener : crafters) ((ICrafting) listener).sendProgressBarUpdate(this, o.ordinal(), value);
        }
        return true;
    }

    @Override
    public void updateProgressBar(int index, int value) {
        if (prompt != null) {
            prompt.receive(index, value);
            return;
        }
        if (review) {
            if (index >= 34 && index < 40) retained[index - 34] = index >= 37 ? (short) value : value & 65535;
            if (index == 40) count = (count & 0xffff0000) | (value & 65535);
            if (index == 41) count = (count & 65535) | (value << 16);
            if (index == 42) shared = (shared & 0xffff0000) | (value & 65535);
            if (index == 43) shared = (shared & 65535) | (value << 16);
            if (index == 45) operation = value;
            if (index == 46) types = Math.min(64, Math.max(0, value));
            if (index == 47) ports = value & 65535;
            if (index == 48) unsafe = value & 65535;
            if (index == 49) normalTypes = Math.min(64, Math.max(0, value));
            if (index >= 50 && index < 50 + details.length) {
                int key = index - 50;
                if (key % 6 == 5) details[key - 1] = (details[key - 1] & 65535) | (value << 16);
                else details[key] = value & 65535;
            }
            if (index == 44) {
                destination = value;
                received = true;
            }
            return;
        }
        if (index == 33) {
            preferred = value;
            return;
        }
        if (index == 32) {
            status = value;
            return;
        }
        if (index == 31) {
            automatic = (value & 1) != 0;
            planned = (value & 2) != 0;
        }
        if (index == 30) {
            linked = (value & 8) != 0;
        }
        if (index == values.length && ultimate) mirror = value;
        if (index >= 0 && index < values.length) values[index] = Option.ALL[index].clamp(value, ultimate);
    }
}
