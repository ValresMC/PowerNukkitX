package org.powernukkitx.level.format.palette;

import io.netty.buffer.ByteBuf;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Caches the version and block state hash for repeated persistent palette NBT entries. */
final class PaletteEntryHashCache {
    static final int MAX_ENTRY_BYTES = 512;
    private static final int MAX_DEPTH = 8;
    static final int SLOT_COUNT = 8192;
    // One entry per slot limits the total retained key bytes to 4 MiB.
    private static final AtomicReferenceArray<Entry> ENTRIES = new AtomicReferenceArray<>(SLOT_COUNT);

    private PaletteEntryHashCache() {
    }

    record Entry(byte[] bytes, int version, int blockHash) {
    }

    static int entryEnd(ByteBuf buffer, int start) {
        final int limit = (int) Math.min(buffer.writerIndex(), (long) start + MAX_ENTRY_BYTES);
        if (limit - start < 3 || buffer.getUnsignedByte(start) != 10) {
            return -1;
        }
        return compoundEnd(buffer, skipString(buffer, start + 1, limit), limit, MAX_DEPTH);
    }

    static int slot(ByteBuf buffer, int start, int end) {
        int hash = 1;
        if (buffer.hasArray()) {
            final byte[] bytes = buffer.array();
            final int offset = buffer.arrayOffset();
            for (int i = start + offset; i < end + offset; i++) {
                hash = 31 * hash + bytes[i];
            }
        } else {
            for (int i = start; i < end; i++) {
                hash = 31 * hash + buffer.getByte(i);
            }
        }
        return (hash ^ (hash >>> 16)) & (SLOT_COUNT - 1);
    }

    static Entry get(ByteBuf buffer, int start, int end, int slot) {
        final Entry entry = ENTRIES.get(slot);
        if (entry == null || entry.bytes.length != end - start) {
            return null;
        }
        if (buffer.hasArray()) {
            final int offset = buffer.arrayOffset();
            return Arrays.equals(buffer.array(), start + offset, end + offset,
                entry.bytes, 0, entry.bytes.length) ? entry : null;
        }
        for (int i = 0; i < entry.bytes.length; i++) {
            if (buffer.getByte(start + i) != entry.bytes[i]) {
                return null;
            }
        }
        return entry;
    }

    static void remember(ByteBuf buffer, int start, int end, int slot, int version, int blockHash) {
        final byte[] bytes = new byte[end - start];
        buffer.getBytes(start, bytes);
        ENTRIES.set(slot, new Entry(bytes, version, blockHash));
    }

    static int size() {
        int size = 0;
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            if (ENTRIES.get(slot) != null) {
                size++;
            }
        }
        return size;
    }

    // Used between test and benchmark runs with no readers active.
    static void clear() {
        for (int slot = 0; slot < SLOT_COUNT; slot++) {
            ENTRIES.set(slot, null);
        }
    }

    // Block state tags normally use only compounds, strings and scalar values. All other shapes
    // are read by the normal NBT parser, as are entries that exceed the scan's bounds.
    private static int compoundEnd(ByteBuf buffer, int pos, int limit, int depth) {
        if (depth == 0) {
            return -1;
        }
        while (pos >= 0 && pos < limit) {
            final int type = buffer.getUnsignedByte(pos++);
            if (type == 0) {
                return pos;
            }
            pos = skipString(buffer, pos, limit);
            if (pos < 0) {
                return -1;
            }
            pos = switch (type) {
                case 1 -> advance(pos, 1, limit);
                case 2 -> advance(pos, 2, limit);
                case 3, 5 -> advance(pos, 4, limit);
                case 4, 6 -> advance(pos, 8, limit);
                case 8 -> skipString(buffer, pos, limit);
                case 10 -> compoundEnd(buffer, pos, limit, depth - 1);
                default -> -1;
            };
        }
        return -1;
    }

    private static int skipString(ByteBuf buffer, int pos, int limit) {
        return limit - pos < Short.BYTES ? -1
            : advance(pos + Short.BYTES, buffer.getUnsignedShortLE(pos), limit);
    }

    private static int advance(int pos, int length, int limit) {
        return length <= limit - pos ? pos + length : -1;
    }
}
