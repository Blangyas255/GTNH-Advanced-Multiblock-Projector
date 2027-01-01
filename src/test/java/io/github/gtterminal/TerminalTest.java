package io.github.gtterminal;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;

public class TerminalTest {

    static int checks;

    static void check(boolean value) {
        if (!value) throw new AssertionError("Failed check " + (checks + 1));
        checks++;
    }

    public static void main(String[] args) {
        Object gridA = new String("same"), gridB = new String("same");
        String token = BoundNetwork.identity(gridA);
        check(!token.isEmpty() && token.equals(BoundNetwork.identity(gridA)));
        check(!token.equals(BoundNetwork.identity(gridB)));
        check(
            BoundNetwork.identity(null)
                .isEmpty());
        ItemStack original = new ItemStack(new Item() {}, 1, 7);
        NBTTagCompound receipt = BulkPayment.receipt(original, 175770, null);
        check(receipt.getInteger("n") == 175770 && receipt.hasKey("item", 10) && !receipt.hasKey("grid"));
        check(MaintenanceTiming.fastDeadline(0, 1000000L, 5000000L) == 35000000L);
        check(MaintenanceTiming.fastDeadline(0, 25000000L, 32000000L) == 38000000L);
        check(MaintenanceTiming.fastDeadline(0, 49000000L, 50000000L) == 50000000L);
        MissingInputs sum = new MissingInputs();
        sum.add(1, 17, 11);
        sum.add(1, 23, 11);
        sum.add(2, 3, 5);
        sum.add(3, 1, 0);
        check(
            sum.count() == 2 && sum.entries.get(1)
                .deficit() == 29);
        check(
            sum.entries.get(2)
                .deficit() == 0
                && sum.entries.get(3)
                    .deficit() == 1);
        sum.add(1, Integer.MAX_VALUE, 0);
        sum.add(0, 10, 0);
        sum.add(4, 1, -1);
        check(sum.omitted == 3 && sum.entries.get(1).required == 40);
        sum.clear();
        sum.add(2, 2147483647, Long.MAX_VALUE);
        check(sum.count() == 0);
        check(Blueprint.STRIDE == 8 + Option.ALL.length);
        for (int n = 1; n <= Blueprint.MAX; n++) {
            int[] legacy = new int[6 * n];
            for (int k = 0; k < legacy.length; k++) legacy[k] = 17 * k - 18;
            ItemStack h = new ItemStack(new Item() {}, 1, 0);
            h.setTagCompound(new NBTTagCompound());
            h.getTagCompound()
                .setIntArray(Blueprint.KEY, legacy);
            int[] data = Blueprint.layout(h);
            check(data.length == n * Blueprint.STRIDE);
            for (int k = 0; k < n; k++) {
                for (int j = 0; j < 6; j++) check(data[k * Blueprint.STRIDE + j] == legacy[k * 6 + j]);
                check(data[k * Blueprint.STRIDE + 6] == 1);
                for (int j = 7; j < Blueprint.STRIDE; j++) check(data[k * Blueprint.STRIDE + j] == 0);
            }
            h.getTagCompound()
                .setIntArray(Blueprint.KEY, data);
            check(java.util.Arrays.equals(Blueprint.layout(h), data));
            check((n * 6) % Blueprint.STRIDE != 0);
        }
        ProjectorTest.run();
        LightFieldTest.run();
        MaintenanceTimingTest.run();
        String[] shared = { "aaa", "bbb" };
        String[][] rows = { shared, { "ccc", "ddd" }, shared };
        RecentLayout layout = new RecentLayout(rows);
        check(layout.same());
        shared[1] = "xxx";
        check(!layout.same());
        shared[1] = "bbb";
        check(layout.same());
        rows[1] = rows[0];
        check(!layout.same());
        rows[1] = new String[] { "ccc", "ddd" };
        check(layout.same());
        rows[0] = null;
        check(!layout.same());
        rows[0] = shared;
        check(layout.same());
        rows[2] = new String[] { "bbb", "aaa" };
        check(!layout.same());
        check(layout.valid() == null && RecentLayout.start(rows) == null);
        check(!layout.schedule(rows, rows, Object.class));
        check(!ChipCheck.owns(rows, layout));
        for (int timer : new int[] { Integer.MIN_VALUE, -1, 0, 1, 2, 3, 50, 1000, Integer.MAX_VALUE }) {
            int due = RecentLayout.sooner(timer);
            check(due > 0 && due <= 2 && (timer <= 0 || due <= timer));
        }
        byte[] initial = new byte[256], replacement = new byte[256], live = new byte[256];
        // All 256 x 256 original/replacement pairs, changing opposite halves separately.
        for (int a = 0; a < 256; a++) {
            for (int b = 0; b < 256; b++) {
                initial[b] = (byte) a;
                replacement[b] = (byte) b;
                live[b] = (byte) ~b;
            }
            LightCalculation.merge(initial, replacement, live);
            for (int b = 0; b < 256; b++) {
                int expected = 0;
                for (int bit = 0; bit <= 4; bit += 4) {
                    int mask = 15 << bit;
                    expected |= (((a & mask) == (b & mask)) ? ~b : b) & mask;
                }
                check((live[b] & 255) == expected);
            }
        }
        VoxelRay view = new VoxelRay(5, 7, 9, 0, 0, 1, 1);
        for (int z = 8; z >= 0; z--, view.next())
            check(view.valid() && view.x() == 3 && view.y() == 2 && view.z() == z);
        check(!view.valid() && !new VoxelRay(5, 7, 9, 0, 0, 3, 0).valid());
        for (int a = -180; a < 180; a += 9) for (int b = -89; b <= 89; b += 7) {
            VoxelRay r = new VoxelRay(177, 119, 177, a, b, 0, 0);
            boolean centre = false;
            while (r.valid()) {
                if (r.x() == 88 && r.y() == 59 && r.z() == 88) centre = true;
                r.next();
            }
            check(centre);
        }
        TierChoice choice = new TierChoice();
        for (Option op : Option.ALL) {
            if (!op.numeric()) {
                check(!choice.accept(TierChoice.PICK + op.ordinal(), true));
                continue;
            }
            for (int n = op.min; n <= op.clamp(9999, true); n++) {
                check(choice.accept(TierChoice.PICK + op.ordinal(), true) && choice.option == null);
                check(choice.accept(TierChoice.PAGE + n / TierChoice.BASE, true) && choice.option == null);
                check(
                    choice.accept(TierChoice.APPLY + n % TierChoice.BASE, true) && choice.option == op
                        && choice.value == n);
                check(!choice.accept(TierChoice.APPLY, true) && choice.option == null);
            }
        }
        check(choice.accept(TierChoice.PICK, false));
        check(!choice.accept(TierChoice.PAGE + 1, false));
        check(!choice.accept(TierChoice.APPLY, false));
        check(choice.accept(TierChoice.PICK, true) && choice.accept(TierChoice.PAGE + 8, true));
        check(!choice.accept(TierChoice.APPLY + 41, true) && choice.option == null);
        ItemStack hand = new ItemStack((Item) null, 1, 0);
        ItemStack[] empty = new ItemStack[36];
        for (Option o : Option.ALL) {
            check(Settings.read(hand, o) == o.min);
            check(o.clamp(Integer.MAX_VALUE) == o.max);
            check(o.clamp(Integer.MIN_VALUE) == o.min);
            for (int i = o.min; i <= o.max; i++) {
                for (int k = 0; k < 5; k++) {
                    int v = o.change(i, k);
                    check(v >= o.min && v <= o.max);
                }
                Settings.set(hand, o, i);
                check(Settings.read(hand, o) == i);
                check(Settings.read(hand.copy(), o) == i);
            }
            Settings.set(hand, o, o.min);
        }
        check(!hand.hasTagCompound());
        hand.setTagCompound(new NBTTagCompound());
        hand.getTagCompound()
            .setString("custom", "untouched");
        ChannelDataAccessor.setChannelData(hand, "pipe", 5);
        Settings.set(hand, Option.MASTER, 7);
        Settings.set(hand, Option.COIL, 6);
        Settings.set(hand, Option.HEIGHT, 12);
        Settings.set(hand, Option.LENGTH, 16);
        Settings.set(hand, Option.HATCH, 1);
        ItemStack before = hand.copy();
        ItemStack trigger = Settings.trigger(hand, empty);
        check(hand.stackSize == 1 && trigger.stackSize == 7);
        check(ChannelDataAccessor.getChannelData(trigger, "coil") == 6);
        check(ChannelDataAccessor.getChannelData(trigger, "height") == 12);
        check(ChannelDataAccessor.getChannelData(trigger, "length") == 16);
        check(ChannelDataAccessor.getChannelData(trigger, "glass") == 7);
        check(ChannelDataAccessor.hasSubChannel(trigger, "gt_hatch"));
        check(ChannelDataAccessor.getChannelData(trigger, "pipe") == 5);
        Settings.set(trigger, Option.COIL, 1);
        check(ItemStack.areItemStacksEqual(before, hand));
        for (Option o : Option.ALL) Settings.set(hand, o, o.min);
        check(ChannelDataAccessor.getChannelData(hand, "pipe") == 5);
        check(!ChannelDataAccessor.hasSubChannel(hand, "gt_hatch"));
        check(
            "untouched".equals(
                hand.getTagCompound()
                    .getString("custom")));
        check(Option.MODE.change(2, 2) == 0);
        check(Option.MASTER.change(644, 4, true) == 648);
        check(Option.MASTER.change(63, 4, false) == 64);
        check(Option.MASTER.change(648, 2, true) == 1);
        check(Option.MASTER.change(645, 1, true) == 644);
        check(Option.MASTER.clamp(-500, true) == 1);
        check(Option.MODE.clamp(5) == 4);
        check(Option.SOURCE.change(1, 2) == 0);
        RunState job = new RunState(true);
        check(job.accept(25) == RunState.Result.MORE);
        check(job.accept(4) == RunState.Result.MORE);
        check(job.accept(-1) == RunState.Result.DONE && job.total == 29);
        check(new RunState(true).accept(0) == RunState.Result.BLOCKED);
        check(new RunState(true).accept(-2) == RunState.Result.UNSUPPORTED);
        check(new RunState(false).accept(13) == RunState.Result.BATCH);
        job = new RunState(true);
        for (int i = 0; i < 5000; i++) check(job.accept(1) == RunState.Result.MORE);
        check(job.accept(-3, 19, false, true, false, false) == RunState.Result.MORE);
        check(job.accept(-1, 0, true, true, false, false) == RunState.Result.MORE);
        check(job.accept(0, 3, false, true, true, false) == RunState.Result.MORE);
        check(job.accept(-3, 0, false, true, false, false) == RunState.Result.DONE && job.total == 5022);
        check(job.accept(-2, 0, false, true, true, false) == RunState.Result.BLOCKED);
        check(job.accept(-1, 0, false, true, false, true) == RunState.Result.UNLOADED);
        for (int i = 0; i < 3; i++) check(job.accept(3, 0, false, true, true, false) == RunState.Result.MORE);
        check(job.accept(3, 0, false, true, true, false) == RunState.Result.BLOCKED);
        System.out.println("PASS: " + checks + " checks on NBT, channel values, button bounds and construction states");
    }
}
