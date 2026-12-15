package org.powernukkitx.level.format.palette;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.Unpooled;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NBTOutputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.nbt.NbtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.powernukkitx.GameMockExtension;
import org.powernukkitx.block.Block;
import org.powernukkitx.block.BlockAir;
import org.powernukkitx.block.BlockID;
import org.powernukkitx.block.BlockState;
import org.powernukkitx.block.BlockUnknown;
import org.powernukkitx.level.format.ChunkSection;
import org.powernukkitx.registry.Registries;
import org.powernukkitx.utils.HashUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks that a cached palette entry read matches the full NBT read it replaces, hit or miss. */
class PaletteEntryHashCacheTest {

    @BeforeEach
    void reset() {
        PaletteEntryHashCache.clear();
    }

    @Test
    void identicalEntriesHitAfterTheFirstRead() throws IOException {
        byte[] stone = stored(state("minecraft:stone", NbtMap.EMPTY), 18168865);
        ByteBuf buf = Unpooled.wrappedBuffer(stone, stone, stone);

        int[] expected = fullRead(Unpooled.wrappedBuffer(stone));
        for (int i = 0; i < 3; i++) {
            if (i > 0) {
                assertNotNull(lookup(buf));
            }
            int[] actual = cachedRead(buf);
            assertEquals(expected[0], actual[0], "stored version");
            assertEquals(expected[1], actual[1], "block state hash");
            assertEquals(stone.length * (i + 1), buf.readerIndex(), "reader position after entry " + i);
        }
        assertEquals(1, PaletteEntryHashCache.size());
    }

    @Test
    void differentVersionsAreDistinguishedAndHashTheSame() throws IOException {
        NbtMap tag = state("minecraft:oak_log", NbtMap.builder().putString("pillar_axis", "y").build());
        byte[] older = stored(tag, 17959425);
        byte[] newer = stored(tag, 18168865);
        byte[] none = stored(tag, 0);

        for (int pass = 0; pass < 2; pass++) {
            int[] a = cachedRead(Unpooled.wrappedBuffer(older));
            int[] b = cachedRead(Unpooled.wrappedBuffer(newer));
            int[] c = cachedRead(Unpooled.wrappedBuffer(none));
            assertEquals(17959425, a[0]);
            assertEquals(18168865, b[0]);
            assertEquals(0, c[0]);
            assertEquals(a[1], b[1], "version is not part of the hash");
            assertEquals(a[1], c[1], "version is not part of the hash");
        }
    }

    @Test
    void hitsMoveEachBufferToItsOwnEnd() throws IOException {
        byte[] entry = stored(state("minecraft:gravel", NbtMap.EMPTY), 18168865);
        cachedRead(Unpooled.wrappedBuffer(entry));

        for (int lead : new int[]{0, 1, 13, 400}) {
            ByteBuf buf = Unpooled.wrappedBuffer(new byte[lead], entry, new byte[]{1, 2, 3});
            buf.readerIndex(lead);
            assertNotNull(lookup(buf), "lead " + lead);
            cachedRead(buf);
            assertEquals(lead + entry.length, buf.readerIndex(), "lead " + lead);
        }
        assertEquals(1, PaletteEntryHashCache.size());
    }

    @Test
    void tagsBeyondTheScanDepthAreNotCached() {
        // Laid out by hand: the NBT writer refuses this depth.
        int depth = 20;
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(10).writeShortLE(0);
        for (int i = 0; i < depth; i++) buf.writeByte(10).writeShortLE(1).writeByte('c');
        for (int i = 0; i <= depth; i++) buf.writeByte(0);

        assertEquals(-1, PaletteEntryHashCache.entryEnd(buf, 0));
        assertEquals(0, buf.readerIndex());
    }

    @Test
    void unknownTagTypesAreNotScanned() throws IOException {
        byte[] entry = stored(state("minecraft:stone", NbtMap.builder().putByte("x", (byte) 1).build()), 18168865);
        // Replace the type byte of "states"'s only child with 13, which no NBT version defines.
        int index = indexOf(entry, new byte[]{1, 1, 0, 'x'});
        assertTrue(index > 0);
        entry[index] = 13;

        assertEquals(-1, PaletteEntryHashCache.entryEnd(Unpooled.wrappedBuffer(entry), 0));
    }

    @Test
    void simultaneousInsertsOfTheSameEntryStoreItOnce() throws Exception {
        byte[] entry = stored(state("minecraft:sand", NbtMap.EMPTY), 18168865);
        int[] expected = fullRead(Unpooled.wrappedBuffer(entry));
        int threads = 16;
        CyclicBarrier start = new CyclicBarrier(threads);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<int[]>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ByteBuf buf = Unpooled.wrappedBuffer(entry);
                    int end = PaletteEntryHashCache.entryEnd(buf, 0);
                    int slot = PaletteEntryHashCache.slot(buf, 0, end);
                    int[] result = fullRead(buf);
                    start.await();
                    PaletteEntryHashCache.remember(buf, 0, end, slot, result[0], result[1]);
                    return result;
                }));
            }
            for (Future<int[]> future : futures) assertArrayEquals(expected, future.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, PaletteEntryHashCache.size());
        assertArrayEquals(expected, cachedRead(Unpooled.wrappedBuffer(entry)));
    }

    @Test
    void entriesWithCollidingHashesReplaceEachOtherWithoutFalseHits() throws IOException {
        // "aa" and "bB" have the same Arrays.hashCode (97 * 31 + 97 == 98 * 31 + 66) and length.
        byte[] first = stored(state("minecraft:collide_aa", NbtMap.EMPTY), 18168865);
        byte[] second = stored(state("minecraft:collide_bB", NbtMap.EMPTY), 18168865);
        assertEquals(Arrays.hashCode(first), Arrays.hashCode(second));

        ByteBuf firstBuf = Unpooled.wrappedBuffer(first);
        ByteBuf secondBuf = Unpooled.wrappedBuffer(second);
        cachedRead(firstBuf);
        assertNull(lookup(secondBuf));
        assertArrayEquals(fullRead(Unpooled.wrappedBuffer(second)), cachedRead(secondBuf));

        assertNull(lookup(firstBuf.readerIndex(0)));
        assertNotNull(lookup(secondBuf.readerIndex(0)));
        assertArrayEquals(fullRead(Unpooled.wrappedBuffer(first)), cachedRead(firstBuf));
        assertEquals(1, PaletteEntryHashCache.size());
    }

    @Test
    void nestedTagsAreScannedToTheSameEndAsTheReader() throws IOException {
        NbtMap states = NbtMap.builder()
                .putCompound("inner", NbtMap.builder().putDouble("d", 1.5).putShort("s", (short) 8).build())
                .build();
        byte[] entry = stored(state("minecraft:custom_nested", states), 18168865);

        assertEquals(entry.length, PaletteEntryHashCache.entryEnd(Unpooled.wrappedBuffer(entry), 0));
        int[] expected = fullRead(Unpooled.wrappedBuffer(entry));
        assertArrayEquals(expected, cachedRead(Unpooled.wrappedBuffer(entry)), "miss");
        assertNotNull(lookup(Unpooled.wrappedBuffer(entry)));
        assertArrayEquals(expected, cachedRead(Unpooled.wrappedBuffer(entry)), "hit");
    }

    @Test
    void listsAndArraysFallBackToTheFullReader() throws IOException {
        NbtMap inner = NbtMap.builder()
                .putIntArray("ints", new int[]{1, 2, 3})
                .putLongArray("longs", new long[]{4L, 5L})
                .putByteArray("bytes", new byte[]{6, 7})
                .putDouble("d", 1.5)
                .putShort("s", (short) 8)
                .build();
        NbtMap states = NbtMap.builder()
                .putCompound("inner", inner)
                .putList("list", NbtType.COMPOUND, List.of(inner, inner))
                .putList("empty", NbtType.END, List.of())
                .build();
        byte[] entry = stored(state("minecraft:custom_nested", states), 18168865);

        assertEquals(-1, PaletteEntryHashCache.entryEnd(Unpooled.wrappedBuffer(entry), 0));
        int[] expected = fullRead(Unpooled.wrappedBuffer(entry));
        assertArrayEquals(expected, cachedRead(Unpooled.wrappedBuffer(entry)));
        assertEquals(0, PaletteEntryHashCache.size());
    }

    @Test
    void truncatedEntriesAreNeverScanned() throws IOException {
        byte[] entry = stored(state("minecraft:stone", NbtMap.EMPTY), 18168865);
        cachedRead(Unpooled.wrappedBuffer(entry));
        for (int length = 0; length < entry.length; length++) {
            ByteBuf truncated = Unpooled.wrappedBuffer(entry, 0, length);
            assertEquals(-1, PaletteEntryHashCache.entryEnd(truncated, 0), "length " + length);
            assertEquals(0, truncated.readerIndex(), "length " + length);
        }
    }

    @Test
    void readerIndexMatchesAFullReadOnMissAndHit() throws IOException {
        byte[] dirt = stored(state("minecraft:dirt", NbtMap.EMPTY), 18168865);
        byte[] lead = new byte[7];
        byte[] trailing = {10, 0, 0};
        ByteBuf buf = Unpooled.wrappedBuffer(lead, dirt, dirt, trailing);
        buf.readerIndex(lead.length);

        assertEquals(lead.length + dirt.length, PaletteEntryHashCache.entryEnd(buf, lead.length));
        assertNull(lookup(buf));
        assertEquals(lead.length, buf.readerIndex(), "a miss must leave the buffer untouched");

        cachedRead(buf);
        assertEquals(lead.length + dirt.length, buf.readerIndex(), "after miss and full read");
        cachedRead(buf);
        assertEquals(lead.length + 2 * dirt.length, buf.readerIndex(), "after hit");
    }

    @Test
    void entriesAboveTheSizeLimitAreNotCached() throws IOException {
        NbtMap states = NbtMap.builder().putString("big", "x".repeat(PaletteEntryHashCache.MAX_ENTRY_BYTES)).build();
        byte[] entry = stored(state("minecraft:custom_big", states), 18168865);

        assertEquals(-1, PaletteEntryHashCache.entryEnd(Unpooled.wrappedBuffer(entry), 0));
        assertArrayEquals(fullRead(Unpooled.wrappedBuffer(entry)), cachedRead(Unpooled.wrappedBuffer(entry)));
        assertEquals(0, PaletteEntryHashCache.size());
    }

    @Test
    void moreUniqueEntriesThanSlotsStillReadCorrectly() throws IOException {
        for (int i = 0; i < PaletteEntryHashCache.SLOT_COUNT + 1; i++) {
            byte[] entry = stored(state("minecraft:custom_" + i, NbtMap.EMPTY), 18168865);
            assertArrayEquals(fullRead(Unpooled.wrappedBuffer(entry)), cachedRead(Unpooled.wrappedBuffer(entry)));
        }
        assertTrue(PaletteEntryHashCache.size() <= PaletteEntryHashCache.SLOT_COUNT);
    }

    @Test
    void concurrentReadersGetCorrectResultsWithinBudget() throws Exception {
        List<byte[]> entries = new ArrayList<>();
        List<int[]> expected = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) {
            byte[] entry = stored(state("minecraft:concurrent_" + (i % 5_000), NbtMap.EMPTY), i % 3);
            entries.add(entry);
            expected.add(fullRead(Unpooled.wrappedBuffer(entry)));
        }

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                final int offset = t * 997;
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < entries.size(); i++) {
                        int index = (i + offset) % entries.size();
                        int[] actual = cachedRead(Unpooled.wrappedBuffer(entries.get(index)));
                        assertArrayEquals(expected.get(index), actual, "entry " + index);
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) future.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertTrue(PaletteEntryHashCache.size() <= PaletteEntryHashCache.SLOT_COUNT);
    }

    private static PaletteEntryHashCache.Entry lookup(ByteBuf buf) {
        int start = buf.readerIndex();
        int end = PaletteEntryHashCache.entryEnd(buf, start);
        return end < 0 ? null : PaletteEntryHashCache.get(buf, start, end, PaletteEntryHashCache.slot(buf, start, end));
    }

    /** The head of {@link Palette#addBlockPalette} before the cache. */
    private static int[] fullRead(ByteBuf buf) throws IOException {
        try (NBTInputStream input = NbtUtils.createReaderLE(new ByteBufInputStream(buf))) {
            NbtMap tag = (NbtMap) input.readTag();
            int storedVersion = tag.getInt("version");
            NbtMapBuilder builder = tag.toBuilder();
            builder.remove("version");
            return new int[]{storedVersion, HashUtils.fnv1a_32_nbt(builder.build()), buf.readerIndex()};
        }
    }

    /** The head of {@link Palette#addBlockPalette} with the cache. */
    private static int[] cachedRead(ByteBuf buf) throws IOException {
        int start = buf.readerIndex();
        int end = PaletteEntryHashCache.entryEnd(buf, start);
        int slot = end < 0 ? -1 : PaletteEntryHashCache.slot(buf, start, end);
        PaletteEntryHashCache.Entry cached = slot < 0 ? null : PaletteEntryHashCache.get(buf, start, end, slot);
        if (cached != null) {
            buf.readerIndex(end);
            return new int[]{cached.version(), cached.blockHash(), end - start};
        }
        int[] result = fullRead(buf);
        if (slot >= 0 && buf.readerIndex() == end) {
            PaletteEntryHashCache.remember(buf, start, end, slot, result[0], result[1]);
        }
        result[2] -= start;
        return result;
    }

    /** Reads through {@link Palette#readFromStoragePersistent}. */
    @Nested
    @ExtendWith(GameMockExtension.class)
    class ThroughPalette {

        @Test
        void aWarmCacheReadsTheSameSectionAsAColdOne() {
            byte[] section = writeSection();

            List<Integer> coldHashes = new ArrayList<>();
            Palette<BlockState> cold = new Palette<>(BlockAir.STATE);
            cold.readFromStoragePersistent(Unpooled.wrappedBuffer(section), recording(coldHashes));
            int stored = PaletteEntryHashCache.size();
            assertTrue(stored > 0, "reading a section must fill the cache");

            List<Integer> warmHashes = new ArrayList<>();
            Palette<BlockState> warm = new Palette<>(BlockAir.STATE);
            warm.readFromStoragePersistent(Unpooled.wrappedBuffer(section), recording(warmHashes));

            assertEquals(coldHashes, warmHashes, "a hit must resolve the same block state hashes");
            assertEquals(stored, PaletteEntryHashCache.size(), "a second read must add nothing");
            for (int i = 0; i < ChunkSection.SIZE; i++) {
                assertEquals(cold.get(i), warm.get(i), "block at " + i);
            }
        }

        /** A section of repeated states, serialised the way the chunk writer does. */
        private byte[] writeSection() {
            BlockState[] states = {
                    Block.get(BlockID.STONE).getBlockState(),
                    Block.get(BlockID.DIRT).getBlockState(),
                    Block.get(BlockID.OAK_LOG).getBlockState(),
                    Block.get(BlockID.GRAVEL).getBlockState(),
                    Block.get(BlockID.BEDROCK).getBlockState(),
            };
            Palette<BlockState> source = new Palette<>(states[0]);
            for (int i = 0; i < ChunkSection.SIZE; i++) source.set(i, states[i % states.length]);

            ByteBuf buf = Unpooled.buffer();
            source.writeToStoragePersistent(buf, BlockState::getBlockStateTag);
            byte[] bytes = new byte[buf.readableBytes()];
            buf.getBytes(buf.readerIndex(), bytes);
            return bytes;
        }

        /** The deserializer the chunk loader uses, recording every hash it is asked for. */
        private RuntimeDataDeserializer<BlockState> recording(List<Integer> hashes) {
            return hash -> {
                hashes.add(hash);
                BlockState state = Registries.BLOCKSTATE.get(hash);
                return state == null ? BlockUnknown.PROPERTIES.getDefaultState() : state;
            };
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static NbtMap state(String name, NbtMap states) {
        return NbtMap.builder().putString("name", name).putCompound("states", states).build();
    }

    private static byte[] stored(NbtMap tag, int version) throws IOException {
        NbtMap withVersion = version == 0 ? tag : tag.toBuilder().putInt("version", version).build();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (NBTOutputStream output = NbtUtils.createWriterLE(bytes)) {
            output.writeTag(withVersion);
        }
        return bytes.toByteArray();
    }
}
