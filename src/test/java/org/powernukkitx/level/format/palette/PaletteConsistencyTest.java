package org.powernukkitx.level.format.palette;

import org.powernukkitx.block.Block;
import org.powernukkitx.block.BlockID;
import org.powernukkitx.block.BlockState;
import org.powernukkitx.block.BlockStateImpl;
import org.powernukkitx.level.format.ChunkSection;
import org.powernukkitx.level.format.bitarray.BitArrayVersion;
import org.powernukkitx.registry.Registries;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Verifies block palette identity lookup, resizing, copying and storage round-trips remain consistent.
 */
public class PaletteConsistencyTest {

    private static BlockState[] states;

    @BeforeAll
    static void init() {
        Registries.POTION.init();
        Registries.BLOCK.init();
        Registries.ITEM.init();
        Registries.ITEM_RUNTIMEID.init();
        String[] ids = {
                BlockID.AIR, BlockID.STONE, BlockID.DIRT, BlockID.GRASS_BLOCK,
                BlockID.GLOWSTONE, BlockID.WATER, BlockID.OAK_LEAVES, BlockID.SAND,
                BlockID.GRAVEL, BlockID.OAK_LOG, BlockID.COBBLESTONE, BlockID.BEDROCK,
                BlockID.DIAMOND_ORE, BlockID.IRON_ORE, BlockID.COAL_ORE, BlockID.GOLD_ORE,
                BlockID.OAK_LEAVES, BlockID.BIRCH_LOG, BlockID.CLAY, BlockID.MOSS_BLOCK,
        };
        states = new BlockState[ids.length];
        for (int i = 0; i < ids.length; i++) {
            states[i] = Block.get(ids[i]).getBlockState();
        }
    }

    private static void assertIndexConsistent(BlockPalette palette) {
        Assertions.assertNull(palette.paletteIndex, "BlockPalette must not use the equality-keyed palette index");
    }

    @Test
    void setGetRoundTripAndResize() {
        BlockPalette palette = new BlockPalette(states[0]);
        BlockState[] expected = new BlockState[ChunkSection.SIZE];

        // Fill with enough distinct states to force at least one onResize (V2 -> larger).
        for (int i = 0; i < ChunkSection.SIZE; i++) {
            BlockState s = states[i % states.length];
            expected[i] = s;
            palette.set(i, s);
        }

        for (int i = 0; i < ChunkSection.SIZE; i++) {
            Assertions.assertEquals(expected[i], palette.get(i), "get(" + i + ") mismatch after sets");
        }
        assertIndexConsistent(palette);

        // Overwrite a swath with a single state and re-verify.
        for (int i = 0; i < 512; i++) {
            expected[i] = states[1];
            palette.set(i, states[1]);
        }
        for (int i = 0; i < ChunkSection.SIZE; i++) {
            Assertions.assertEquals(expected[i], palette.get(i), "get(" + i + ") mismatch after overwrite");
        }
        assertIndexConsistent(palette);
    }

    @Test
    void blockPaletteUsesReferenceIdentityPastGenericIndexThreshold() {
        BlockStateImpl original = (BlockStateImpl) states[0];
        BlockStateImpl equalButDistinct = new BlockStateImpl(
                original.identifier(),
                original.blockhash(),
                original.specialValue(),
                original.blockPropertyValues(),
                original.blockStateTag()
        );

        Assertions.assertNotSame(original, equalButDistinct);
        Assertions.assertEquals(original, equalButDistinct);

        BlockPalette palette = new BlockPalette(states[0]);
        for (int i = 1; i < states.length; i++) {
            palette.set(i, states[i]);
        }

        Assertions.assertTrue(palette.palette.size() > 16);
        assertIndexConsistent(palette);

        int previousSize = palette.palette.size();
        palette.set(128, equalButDistinct);

        Assertions.assertEquals(previousSize + 1, palette.palette.size());
        Assertions.assertSame(equalButDistinct, palette.get(128));

        palette.set(129, equalButDistinct);

        Assertions.assertEquals(previousSize + 1, palette.palette.size());
        Assertions.assertSame(equalButDistinct, palette.get(129));
    }

    @Test
    void copyToKeepsIndexConsistent() {
        BlockPalette src = new BlockPalette(states[0]);
        for (int i = 0; i < ChunkSection.SIZE; i++) {
            src.set(i, states[i % states.length]);
        }

        BlockPalette dst = new BlockPalette(states[0]);
        // Dirty dst first so copyTo must fully replace its palette + index.
        for (int i = 0; i < 64; i++) dst.set(i, states[(i + 3) % states.length]);

        src.copyTo(dst);

        for (int i = 0; i < ChunkSection.SIZE; i++) {
            Assertions.assertEquals(src.get(i), dst.get(i), "copyTo value mismatch at " + i);
        }
        assertIndexConsistent(dst);

        // After copy, setting new values on dst must still resolve indices correctly.
        dst.set(0, states[5]);
        Assertions.assertEquals(states[5], dst.get(0));
        assertIndexConsistent(dst);
    }

    @Test
    void storageRuntimeRoundTrip() {
        BlockPalette original = new BlockPalette(states[0], BitArrayVersion.V2);
        for (int i = 0; i < ChunkSection.SIZE; i++) {
            original.set(i, states[i % states.length]);
        }

        ByteBuf buf = Unpooled.buffer();
        try {
            original.writeToStorageRuntime(buf, BlockState::blockStateHash, null);

            BlockPalette restored = new BlockPalette(states[0], BitArrayVersion.V2);
            restored.readFromStorageRuntime(buf, hash -> Registries.BLOCKSTATE.get(hash), null);

            for (int i = 0; i < ChunkSection.SIZE; i++) {
                Assertions.assertEquals(original.get(i), restored.get(i), "round-trip mismatch at " + i);
            }
            // The deserialize path clears+appends via the routed helpers — index must be consistent afterwards.
            assertIndexConsistent(restored);

            // And the restored palette must still accept new sets correctly.
            restored.set(10, states[7]);
            Assertions.assertEquals(states[7], restored.get(10));
            assertIndexConsistent(restored);
        } finally {
            buf.release();
        }
    }

    @Test
    void emptySectionKeepsUntouchedLayerCompact() {
        ChunkSection section = new ChunkSection((byte) 0);
        Assertions.assertEquals(BitArrayVersion.V0, section.blockLayer()[0].bitArray.version());
        Assertions.assertEquals(BitArrayVersion.V0, section.blockLayer()[1].bitArray.version());

        section.setBlockState(1, 2, 3, states[1], 0);

        Assertions.assertSame(states[1], section.getBlockState(1, 2, 3));
        Assertions.assertSame(states[0], section.getBlockState(1, 2, 4));
        Assertions.assertTrue(section.blockLayer()[1].isEmpty());
        Assertions.assertEquals(0, section.blockLayer()[1].bitArray.words().length);
    }

    @Test
    void oldAndCompactPersistentPalettesCanShareASection() {
        BlockPalette old = new BlockPalette(states[1], BitArrayVersion.V2);
        BlockPalette compact = new BlockPalette(states[5], BitArrayVersion.V0);
        ByteBuf buffer = Unpooled.buffer();
        try {
            old.writeToStoragePersistent(buffer, BlockState::getBlockStateTag);
            final int compactTagStart = buffer.writerIndex() + 1;
            compact.writeToStoragePersistent(buffer, BlockState::getBlockStateTag);
            final int compactTagEnd = PaletteEntryHashCache.entryEnd(buffer, compactTagStart);
            Assertions.assertEquals(buffer.writerIndex(), compactTagEnd);

            for (int pass = 0; pass < 2; pass++) {
                buffer.readerIndex(0);
                BlockPalette first = new BlockPalette(states[0]);
                BlockPalette second = new BlockPalette(states[0]);
                first.readFromStoragePersistent(buffer, Registries.BLOCKSTATE::get);
                second.readFromStoragePersistent(buffer, Registries.BLOCKSTATE::get);

                Assertions.assertEquals(BitArrayVersion.V0, first.bitArray.version());
                Assertions.assertEquals(BitArrayVersion.V0, second.bitArray.version());
                Assertions.assertSame(states[1], first.get(ChunkSection.SIZE - 1));
                Assertions.assertSame(states[5], second.get(ChunkSection.SIZE - 1));
                Assertions.assertFalse(first.isEmpty());
                Assertions.assertFalse(buffer.isReadable());
                final int slot = PaletteEntryHashCache.slot(buffer, compactTagStart, compactTagEnd);
                Assertions.assertNotNull(PaletteEntryHashCache.get(buffer, compactTagStart, compactTagEnd, slot));

                first.set(10, states[0]);
                Assertions.assertSame(states[0], first.get(10));
                Assertions.assertSame(states[1], first.get(11));
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    void compactNetworkPaletteReadsExactlyOneBlockHash() {
        BlockPalette source = new BlockPalette(states[1], BitArrayVersion.V0);
        ByteBuf buffer = Unpooled.buffer();
        try {
            source.writeToNetwork(buffer, BlockState::blockStateHash);
            BlockPalette restored = new BlockPalette(states[0]);
            restored.readFromNetwork(buffer, Registries.BLOCKSTATE::get);

            Assertions.assertSame(states[1], restored.get(ChunkSection.SIZE - 1));
            Assertions.assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
    }
}
