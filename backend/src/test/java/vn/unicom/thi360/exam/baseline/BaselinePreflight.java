package vn.unicom.thi360.exam.baseline;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Checks of the inputs, before anything is compared or recorded. */
public final class BaselinePreflight {
    /** SHA-256 of {@code src/test/resources/baseline}; the same value is in {@code run-manifest.json} of the run. */
    static final String CORPUS_SHA256 = "519b8d35d241d92ce7e091bfcd178f19abea19272edbe0e9be2dee21eeb391d8";

    private BaselinePreflight() {
    }

    static void requireCorpus(Path corpus, String expected) {
        String actual = digest(corpus);
        if (!actual.equals(expected)) {
            throw new IllegalStateException("baseline corpus changed: expected SHA-256 " + expected + ", actual " + actual);
        }
    }

    static void requireRecordable(Path product, String expected) {
        String actual = digest(product);
        if (!actual.equals(expected)) {
            throw new IllegalStateException("baseline.record refused: the product tree is not B, expected SHA-256 " + expected
                    + ", actual " + actual);
        }
    }

    /** SHA-256 over {@code "<sha256 of file>  <relative path>\n"} of every file, sorted by the bytes of its path. */
    static String digest(Path root) {
        try (var files = Files.walk(root)) {
            List<String> lines = files.filter(Files::isRegularFile)
                    .map(file -> root.relativize(file).toString().replace('\\', '/'))
                    .sorted((a, b) -> java.util.Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8),
                            b.getBytes(StandardCharsets.UTF_8)))
                    .map(name -> sha256(read(root.resolve(name))) + "  " + name + "\n").toList();
            return sha256(String.join("", lines).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
