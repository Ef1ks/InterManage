package com.intermanage.backend.collector.component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import org.springframework.stereotype.Component;

/**
 * Programy kolektorów w zasobach backendu ({@code resources/collector}): Windows CE składa {@code collector/build.ps1},
 * Androida {@code collector-android/build.ps1}. Wdrożenie z nowszą wersją = kolektory ją pobiorą. Każdy kolektor widzi
 * tylko program swojego systemu, bo wersje obu numeruje się osobno.
 */
@Component
public class CollectorProgram {

    public static final String SETUP = "IntermanageSetup.exe";
    public static final String ANDROID = "retilo-kolektor.apk";

    /** Android podaje wersję jako {@code android/1.0.0}, Windows CE sam numer. */
    private static final String ANDROID_PREFIX = "android/";
    private static final String FOLDER = "/collector/";

    /** Plik wersji programu. */
    public record ProgramFile(byte[] content, String sha256) {
    }

    /** Wersja programu do pobrania przez kolektory jednego systemu. */
    public record Release(String version, Map<String, ProgramFile> files) {
    }

    private final Release windows;
    private final Release android;
    private final byte[] setup;

    public CollectorProgram() {
        windows = release("program.properties");
        android = release("android.properties");
        setup = read(SETUP);
    }

    /** Program dla kolektora, który przedstawił się tą wersją; pusty = nie ma czego pobierać. */
    public Optional<Release> forCollector(String collectorVersion) {
        return Optional.ofNullable(isAndroid(collectorVersion) ? android : windows);
    }

    /** Numer nowszej wersji dla kolektora z tą wersją; {@code null}, gdy ma aktualną albo jeszcze się nie łączył. */
    public String newVersionFor(String collectorVersion) {
        if (collectorVersion == null) {
            return null;
        }
        String number = isAndroid(collectorVersion) ? collectorVersion.substring(ANDROID_PREFIX.length())
                : collectorVersion;
        return forCollector(collectorVersion).map(Release::version).filter(latest -> !latest.equals(number))
                .orElse(null);
    }

    /** Instalator na Windows CE. */
    public Optional<byte[]> setup() {
        return Optional.ofNullable(setup);
    }

    /** Aplikacja na Androida do pierwszej instalacji. */
    public Optional<byte[]> androidApp() {
        return Optional.ofNullable(android).map(release -> release.files().get(ANDROID)).map(ProgramFile::content);
    }

    private static boolean isAndroid(String collectorVersion) {
        return collectorVersion != null && collectorVersion.startsWith(ANDROID_PREFIX);
    }

    private static Release release(String description) {
        byte[] content = read(description);
        if (content == null) {
            return null;
        }
        Properties properties = new Properties();
        try {
            properties.load(new ByteArrayInputStream(content));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        Map<String, ProgramFile> files = new LinkedHashMap<>();
        for (String name : properties.getProperty("files", "").split(",")) {
            byte[] file = read(name);
            if (file == null) {
                throw new IllegalStateException("Brak pliku programu kolektora: " + name);
            }
            files.put(name, new ProgramFile(file, sha256(file)));
        }
        return new Release(properties.getProperty("version"), Map.copyOf(files));
    }

    private static byte[] read(String name) {
        try (InputStream stream = CollectorProgram.class.getResourceAsStream(FOLDER + name)) {
            return stream == null ? null : stream.readAllBytes();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
