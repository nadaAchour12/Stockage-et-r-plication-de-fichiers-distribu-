package dfs.storage;

import dfs.common.ChecksumException;
import dfs.common.Checksums;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class BlockStoreTest {
    @TempDir Path dir;

    @Test
    void putGetDeleteAndAccounting() throws Exception {
        BlockStore s = new BlockStore(dir);
        byte[] data = "bonjour".getBytes();
        String sha = Checksums.sha256Hex(data);
        assertEquals(sha, s.put("abc-1", new ByteArrayInputStream(data), data.length, sha));
        assertTrue(s.has("abc-1"));
        assertEquals(7, s.usedBytes());
        assertArrayEquals(data, Files.readAllBytes(s.path("abc-1")));
        assertEquals(1, s.listBlocks().size());
        assertTrue(s.delete("abc-1"));
        assertEquals(0, s.usedBytes());
        assertFalse(s.delete("abc-1"));
    }

    @Test
    void badChecksumIsRejectedAndLeavesNothing() throws Exception {
        BlockStore s = new BlockStore(dir);
        byte[] data = new byte[100];
        assertThrows(ChecksumException.class,
                () -> s.put("abc-2", new ByteArrayInputStream(data), data.length, "00"));
        assertFalse(s.has("abc-2"));
        try (var files = Files.list(dir)) { assertEquals(0, files.count()); }
    }

    @Test
    void truncatedStreamIsRejected() throws Exception {
        BlockStore s = new BlockStore(dir);
        assertThrows(IOException.class, () -> s.put("abc-3", new ByteArrayInputStream(new byte[10]), 20, null));
        assertFalse(s.has("abc-3"));
    }

    @Test
    void pathTraversalIsRejected() throws Exception {
        BlockStore s = new BlockStore(dir);
        assertThrows(IOException.class, () -> s.has("../../etc/passwd"));
    }
}
