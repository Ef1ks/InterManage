package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.assistant.component.AssistantFiles;
import com.intermanage.backend.assistant.component.AssistantPhotoReader.Photo;
import com.intermanage.backend.common.component.XlsReader;
import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.common.exception.ApiException;

/** Pliki do pytania asystenta: rodzaj poznany po zawartości i tekst, który dostaje model. */
class AssistantFilesTests {

    private final AssistantFiles files = new AssistantFiles(new XlsxReader(), new XlsReader());

    @Test
    void textFilesKeepPolishLettersInBothEncodings() {
        String csv = "Nazwa;Ilość\nŻurek śląski;3";
        assertThat(only("a.csv", csv.getBytes(StandardCharsets.UTF_8)).text()).isEqualTo(csv);
        assertThat(only("b.csv", csv.getBytes(Charset.forName("windows-1250"))).text()).isEqualTo(csv);
        assertThat(only("c.txt", csv.getBytes(StandardCharsets.UTF_16)).text()).contains("Żurek śląski");
        Photo page = only("d.html", "<html><script>zlo()</script><p>Cena &amp; stan</p></html>".getBytes());
        assertThat(page.text()).contains("Cena & stan").doesNotContain("zlo", "<");
        assertThat(page.contentType()).startsWith("text/plain");
        assertThat(only("e.rtf", "{\\rtf1{\\fonttbl{\\f0 Arial;}}Ser \\'bf\\'f3\\'b3ty\\par 12 szt}"
                .getBytes(StandardCharsets.US_ASCII)).text()).contains("Ser żółty").doesNotContain("Arial");
    }

    @Test
    void officeAndArchivesBecomeText() throws IOException {
        byte[] word = zip(Map.of("word/document.xml", ("<w:document><w:p><w:t>Zwrot</w:t></w:p><w:p><w:t>5 kg</w:t></w:p>"
                + "</w:document>").getBytes(StandardCharsets.UTF_8)));
        assertThat(only("pismo.docx", word).text()).contains("Zwrot\n5 kg");
        List<Photo> unpacked = files.read("paczka.zip", zip(new TreeMap<>(Map.of("a.txt", "jeden".getBytes(), "b/c.docx",
                word))));
        assertThat(unpacked).extracting(Photo::name).containsExactly("a.txt", "c.docx");
        assertThatThrownBy(() -> files.read("x.zip", zip(Map.of("w.zip", zip(Map.of("a.txt", "a".getBytes()))))))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void oldImageFormatsBecomePngAndUnknownFilesAreRefused() throws IOException {
        for (String format : List.of("gif", "bmp", "tiff")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertThat(ImageIO.write(new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB), format, out)).isTrue();
            assertThat(only("obraz." + format, out.toByteArray()).contentType()).as(format).isEqualTo("image/png");
        }
        assertThatThrownBy(() -> files.read("program.exe", new byte[] {77, 90, 0, 3})).isInstanceOf(ApiException.class)
                .hasMessageContaining("program.exe");
    }

    private Photo only(String name, byte[] content) {
        List<Photo> read = files.read(name, content);
        assertThat(read).hasSize(1);
        return read.getFirst();
    }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
            }
        }
        return out.toByteArray();
    }
}
