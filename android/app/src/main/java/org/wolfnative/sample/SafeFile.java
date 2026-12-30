package org.wolfnative.sample;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Writes a file whole or not at all: the new contents go to a file beside it, reach the storage, and only then take its
 * name. A phone that turns off or a full disk leaves the former file as it was.
 */
public final class SafeFile {
    private SafeFile() { }

    /** Always the same name, so what a cut left behind is replaced by the next write. */
    static File temporary(File file) { return new File(file.getParentFile(), "." + file.getName() + ".tmp"); }

    public static void write(File file, byte[] content) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        Path temp = temporary(file).toPath();
        boolean done = false;
        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                out.write(content);
                out.getFD().sync();
            }
            Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            done = true;
        } finally {
            if (!done) temp.toFile().delete();
        }
    }
}
