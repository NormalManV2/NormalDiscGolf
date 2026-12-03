package normalmanv2.normalDiscGolf.impl.resourcepack;

import normalmanv2.normalDiscGolf.impl.disc.DiscCatalog;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builds the same stock assets used on a live server from the packaged plugin JAR. */
public final class ResourcePackExport {
    private ResourcePackExport() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Pass the release pack output directory");
        Path directory = Files.createDirectories(Path.of(args[0]));
        var catalog = DiscCatalog.stock();
        byte[] standard = build(catalog, null, false, false);
        Files.write(directory.resolve("NormalDiscGolfPack-1.19.4.zip"), build(catalog, new LegacyDiscModels(catalog), false, false));
        Files.write(directory.resolve("NormalDiscGolfPack-1.21.8.zip"), standard);
        Files.write(directory.resolve("NormalDiscGolfPack-26.3.zip"), standard);
        Files.write(directory.resolve("NormalDiscGolfPack-26.3-native.zip"), build(catalog, null, true, true));
    }

    static byte[] build(DiscCatalog catalog, LegacyDiscModels legacyModels, boolean nativeDiscShaders,
                        boolean nativeMenuShaders) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            entry(zip, "pack.mcmeta", legacyModels != null
                    ? "{\"pack\":{\"pack_format\":13,\"description\":\"Normal Disc Golf • Parkland\"}}"
                    : """
                    {"pack":{"pack_format":64,"supported_formats":[64,97],
                    "min_format":[64,0],"max_format":[97,1],"description":"Normal Disc Golf • Parkland"}%s}
                    """.formatted(nativeDiscShaders || nativeMenuShaders ? NativeDiscShaders.OVERLAY_METADATA : ""));
            DiscPackModels.write(zip, catalog);
            MenuTextures.write(zip);
            if (legacyModels != null) legacyModels.write(zip);
            if (nativeDiscShaders || nativeMenuShaders) NativeDiscShaders.writeShader(zip);
            if (nativeDiscShaders) NativeDiscShaders.writeDiscs(zip, catalog);
            if (nativeMenuShaders) MenuTextures.writeShaderIcons(zip);
        }
        return bytes.toByteArray();
    }

    static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        entry(zip, name, content.getBytes(StandardCharsets.UTF_8));
    }

    static void entry(ZipOutputStream zip, String name, byte[] content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0);
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }
}
