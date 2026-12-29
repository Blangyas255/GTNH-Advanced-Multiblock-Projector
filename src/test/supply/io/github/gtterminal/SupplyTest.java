package io.github.gtterminal;

import java.util.function.Predicate;

import com.gtnewhorizon.structurelib.util.InventoryUtility;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

public class SupplyTest {
    private static final Item casing = new Item(), bag = new Item();
    private static ItemStack c(int count, int meta) { return new ItemStack(casing, count, meta); }

    /** An inventory whose indexed extraction and full enumerations can be counted separately. */
    private static final class Remote implements InventoryUtility.ItemStackExtractor {
        int scans, exact, remaining = 12;
        boolean allowed = true;
        final EntityPlayerMP owner;

        Remote(EntityPlayerMP owner) { this.owner = owner; }
        public boolean isAPIImplemented(APIType type) { return true; }
        public boolean isValidSource(ItemStack source, EntityPlayerMP actor) {
            assert owner == actor;
            return source.getItem() == bag;
        }
        public int getItem(ItemStack source, ItemStack requested, boolean simulate, EntityPlayerMP actor) {
            exact++;
            if (!allowed || requested.getItem()!=casing || requested.meta!=9) return 0;
            int n = Math.min(requested.stackSize, remaining);
            if (!simulate) remaining -= n;
            return n;
        }
        public int takeFromStack(Predicate<ItemStack> filter, boolean simulate, int count,
                InventoryUtility.ItemStackCounter store, ItemStack source, ItemStack requested, EntityPlayerMP actor) {
            scans++;
            ItemStack sample = c(remaining, 9);
            if (!allowed || remaining == 0 || !filter.test(sample)) return 0;
            int n = Math.min(remaining, count);
            store.add(sample, n);
            if (!simulate) remaining -= n;
            return n;
        }
    }

    public static void main(String[] args) {
        EntityPlayerMP p = new EntityPlayerMP();
        ItemStack[] slots = p.inventory.mainInventory = new ItemStack[37];
        slots[36] = c(64,5);
        slots[0] = new ItemStack(bag,1,0);
        slots[2] = c(2,5);
        slots[5] = c(7,12);
        slots[35] = c(3,5);
        p.inventory.armorInventory[0] = c(10,5);
        Remote remote = new Remote(p);
        InventoryUtility.registerStackExtractor("test", remote);
        try (AeSupply local = AeSupply.create(p,false)) {
            assert local.takeAll(c(4,5),true);
            assert slots[2].stackSize==2 && slots[35].stackSize==3;
            assert !local.takeAll(c(6,5),false);
            assert local.consumed()==0;
            assert local.takeAll(c(4,5),false);
            assert slots[2]==null && slots[35].stackSize==1;
            assert local.consumed()==4;
            assert local.takeOne(c(1,5),false) && slots[35]==null;
            assert !local.takeOne(c(1,5),false);
            assert slots[36].stackSize==64 && p.inventory.armorInventory[0].stackSize==10;
            assert slots[5].stackSize==7 && remote.scans==0 && remote.exact==0;
            assert local.take(s->true,false,0).isEmpty();
            assert local.consumed()==5 && p.inventory.dirty==0 && p.inventoryContainer.sync==0;
        }
        assert p.inventory.dirty==1 && p.inventoryContainer.sync==1;
        slots[3] = c(64,7);
        slots[4] = c(64,7);
        slots[1] = c(1,7);
        slots[1].stackTagCompound = new NBTTagCompound();
        slots[1].stackTagCompound.setBoolean("custom",true);
        AeSupply many = AeSupply.create(p,false);
        try (AeSupply local = many) {
            for (int i=0; i<128; i++) {
                assert local.takeOne(c(1,7),true) && local.consumed()==i;
                assert local.takeOne(c(1,7),false);
            }
            assert slots[3]==null && slots[4]==null && slots[1]!=null;
            assert !local.takeOne(c(1,7),false);
            assert p.inventoryContainer.sync==1;
            throw new IllegalStateException("simulated controller failure");
        } catch (IllegalStateException expected) {
            assert "simulated controller failure".equals(expected.getMessage());
        }
        many.close();
        assert many.consumed()==128 && p.inventory.dirty==2 && p.inventoryContainer.sync==2;
        try (AeSupply local=AeSupply.create(p,false)) {
            ItemStack copy=local.takeOne(s->s.getItem()==casing && s.meta==12,true);
            assert copy.stackSize==1 && copy!=slots[5] && slots[5].stackSize==7;
            assert local.consumed()==0;
        }
        assert p.inventoryContainer.sync==2;
        try (AeSupply ext=AeSupply.create(p,true)) {
            Predicate<ItemStack> wanted=s->s.getItem()==casing && s.meta==9;
            assert ext.takeOne(c(1,9),true) && remote.scans==0 && ext.consumed()==0;
            assert ext.takeOne(c(1,9),false) && remote.exact==2 && ext.consumed()==1;
            ItemStack preview=ext.takeOne(wanted,true);
            assert preview!=null && remote.scans==1;
            preview.meta=12; // A caller's mutable result must not affect the candidate.
            assert ext.takeOne(wanted,false).meta==9 && remote.scans==1 && remote.remaining==10;
            assert ext.consumed()==2;
            remote.allowed=false;
            assert ext.takeOne(wanted,false)==null && remote.remaining==10 && ext.consumed()==2;
            remote.allowed=true;
            assert !ext.takeAll(c(11,9),false) && remote.remaining==10;
            assert ext.takeAll(c(3,9),false) && remote.remaining==7 && ext.consumed()==5;
            int scans=remote.scans;
            assert ext.takeAll(wanted,true,3) && remote.scans==scans+1 && remote.remaining==7;
            assert ext.takeAll(wanted,false,3) && remote.remaining==4 && ext.consumed()==8;
            assert ext.take(wanted,false,8).get(c(1,9))==4 && ext.consumed()==12;
            assert !ext.takeOne(c(1,9),false) && ext.consumed()==12;
            assert ext.failedDebit();
        }
        remote.remaining=3;
        try (AeSupply ext=AeSupply.create(p,true)) {
            ItemStack one=c(1,9);
            int queries=remote.exact;
            ext.beginElement();
            assert ext.takeOne(one,true);
            assert ext.takeOne(one,true) && remote.exact==queries+1;
            assert ext.takeOne(one,false) && remote.remaining==2 && !ext.failedDebit();
            ext.endElement();
            ext.beginElement();
            assert ext.takeOne(one,true) && remote.exact==queries+3;
            ext.endElement();
            ext.beginElement();
            assert ext.takeOne(one,true) && remote.exact==queries+4;
            remote.allowed=false;
            assert !ext.takeOne(one,false) && ext.failedDebit();
            assert ext.consumed()==1 && remote.remaining==2;
            ext.endElement();
        }
        System.out.println("PASS: 128 local withdrawals / 1 sync, simulation, shortfall, NBT, armor, offhand, "
            + "provider access recheck, indexed extraction and per-pass consumption");
    }
}
