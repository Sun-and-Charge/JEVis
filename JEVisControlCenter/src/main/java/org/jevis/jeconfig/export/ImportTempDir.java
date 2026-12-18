/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.export;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * The folder an import archive is unpacked into. It is deleted when the import ends (also after an error or a
 * cancel); folders left by an import that was killed are deleted at the start of the next import. A lock file held
 * while the import runs keeps a running import of another Control Center from being cleaned away.
 */
final class ImportTempDir implements Closeable {
    private static final Logger logger = LogManager.getLogger(ImportTempDir.class);
    static final String PREFIX = "jevis-import-";
    static final String LOCK_FILE = ".import.lock";

    final Path dir;
    private final FileChannel lockChannel;
    private final FileLock lock;

    private ImportTempDir(Path dir, FileChannel lockChannel, FileLock lock) {
        this.dir = dir;
        this.lockChannel = lockChannel;
        this.lock = lock;
    }

    /** removes leftovers in {@code root}, then creates a new locked folder there */
    static ImportTempDir create(Path root) throws IOException {
        long freed = cleanLeftovers(root);
        if (freed > 0) logger.info("Removed {} MB of leftover import folders in {}", freed / (1024 * 1024), root);
        Path dir = Files.createTempDirectory(root, PREFIX).toAbsolutePath();
        FileChannel channel = FileChannel.open(dir.resolve(LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        return new ImportTempDir(dir, channel, channel.lock());
    }

    static ImportTempDir create() throws IOException {
        return create(Paths.get(System.getProperty("java.io.tmpdir")));
    }

    /**
     * Deletes the import folders in {@code root} that no running import holds.
     *
     * @return the bytes freed
     */
    static long cleanLeftovers(Path root) {
        long freed = 0;
        if (!Files.isDirectory(root)) return 0;
        try (DirectoryStream<Path> folders = Files.newDirectoryStream(root, PREFIX + "*")) {
            for (Path folder : folders) {
                if (!Files.isDirectory(folder) || inUse(folder)) continue;
                freed += deleteTree(folder);
            }
        } catch (IOException e) {
            logger.warn("Could not look for leftover import folders in {}", root, e);
        }
        return freed;
    }

    private static boolean inUse(Path folder) {
        Path lockFile = folder.resolve(LOCK_FILE);
        if (!Files.exists(lockFile)) return false;
        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.WRITE)) {
            FileLock lock = channel.tryLock();
            if (lock == null) return true;
            lock.release();
            return false;
        } catch (OverlappingFileLockException e) {
            return true;
        } catch (IOException e) {
            /* Windows refuses to open a file another process holds locked */
            return true;
        }
    }

    /** @return the bytes of the files deleted */
    static long deleteTree(Path folder) {
        long[] bytes = {0};
        try (Stream<Path> paths = Files.walk(folder)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    long size = Files.isRegularFile(path) ? Files.size(path) : 0;
                    Files.delete(path);
                    bytes[0] += size;
                } catch (IOException e) {
                    logger.warn("Could not delete {}", path, e);
                }
            });
        } catch (IOException e) {
            logger.warn("Could not delete the import folder {}", folder, e);
        }
        return bytes[0];
    }

    /** releases the lock and deletes the folder */
    @Override
    public void close() {
        try {
            if (lock.isValid()) lock.release();
            lockChannel.close();
        } catch (IOException e) {
            logger.warn("Could not release the import lock in {}", dir, e);
        }
        long freed = deleteTree(dir);
        logger.info("Deleted the import folder {} ({} MB)", dir, freed / (1024 * 1024));
    }
}
