package org.powernukkitx.item.customitem;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.powernukkitx.ServerMockFixture;
import org.powernukkitx.TestUtils;
import org.powernukkitx.block.Block;
import org.powernukkitx.block.BlockID;
import org.powernukkitx.item.ItemTool;
import org.powernukkitx.item.enchantment.Enchantment;
import org.powernukkitx.nbt.tag.CompoundTag;
import org.powernukkitx.registry.ItemRegistry;
import org.powernukkitx.registry.Registries;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ExternalCustomToolMiningTest {
    private static final String IDENTIFIER = "test:external_mining_pickaxe";

    @BeforeAll
    static void boot() {
        ServerMockFixture.boot();
        Registries.ITEM.init();
    }

    @Test
    void efficiencyWorksWithoutTheCustomItemInterface() {
        checkMiningTime(true, 2.25 / 34);
    }

    @Test
    void explicitDisabledEfficiencyIsRespected() {
        checkMiningTime(false, 2.25 / 8);
    }

    private void checkMiningTime(boolean useEfficiency, double expectedSeconds) {
        CompoundTag digger = new CompoundTag().putBoolean("use_efficiency", useEfficiency);
        CustomItemDefinition definition = new CustomItemDefinition(IDENTIFIER,
            new CompoundTag().putCompound("components", new CompoundTag().putCompound("minecraft:digger", digger)),
            ItemTool.TOOL);
        @SuppressWarnings("unchecked")
        Map<String, CustomItemDefinition> definitions = (Map<String, CustomItemDefinition>)
            TestUtils.getField(ItemRegistry.class, null, "CUSTOM_ITEM_DEFINITIONS");
        CustomItemDefinition previous = definitions.put(IDENTIFIER, definition);
        try {
            ExternalPickaxe tool = new ExternalPickaxe();
            assertSame(definition, tool.definition());
            assertSame(definition, tool.getCustomDefinition());
            assertSame(digger, tool.getCustomItemComponent("minecraft:digger"));
            tool.addEnchantment(Enchantment.getEnchantment(Enchantment.ID_EFFICIENCY).setLevel(5));

            assertEquals(5, tool.getEnchantmentLevel(Enchantment.ID_EFFICIENCY));
            assertEquals(expectedSeconds, Block.get(BlockID.STONE).calculateBreakTime(tool), 1e-9);
        } finally {
            if (previous == null) {
                definitions.remove(IDENTIFIER);
            } else {
                definitions.put(IDENTIFIER, previous);
            }
        }
    }

    private static class ExternalPickaxe extends ItemTool {
        ExternalPickaxe() {
            super(IDENTIFIER);
        }

        @Override
        public boolean isPickaxe() {
            return true;
        }

        @Override
        public int getTier() {
            return 10;
        }

        @Override
        public Integer getDiggerSpeed(Block block) {
            return block != null && block.getToolType() == TYPE_PICKAXE ? 8 : null;
        }
    }
}
