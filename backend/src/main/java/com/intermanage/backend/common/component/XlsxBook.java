package com.intermanage.backend.common.component;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.intermanage.backend.common.exception.ApiException;

/**
 * Skoroszyt .xlsx z kilkoma arkuszami i setkami tysięcy wierszy: wiersze idą od razu do plików tymczasowych, więc nie
 * zajmują pamięci, a arkusze można uzupełniać na zmianę. Komórki jak w {@link XlsxWriter}. {@link #close} usuwa pliki.
 */
public final class XlsxBook implements AutoCloseable {

    /** Najwięcej wierszy w arkuszu Excela. */
    private static final int MAX_ROWS = 1_048_576;

    private final List<Sheet> sheets = new ArrayList<>();

    /** Dodaje arkusz z przypiętym nagłówkiem i filtrem; kolejność arkuszy jak kolejność wywołań. */
    public Sheet sheet(String name, List<XlsxWriter.Column> columns) {
        try {
            Sheet sheet = new Sheet(name, columns);
            sheets.add(sheet);
            return sheet;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public byte[] finish() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            StringBuilder types = new StringBuilder();
            StringBuilder list = new StringBuilder();
            StringBuilder relations = new StringBuilder();
            for (int i = 1; i <= sheets.size(); i++) {
                types.append("<Override PartName=\"/xl/worksheets/sheet").append(i).append(".xml\" ContentType=\"")
                        .append("application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                list.append("<sheet name=\"").append(XlsxWriter.escape(sheets.get(i - 1).name)).append("\" sheetId=\"")
                        .append(i).append("\" r:id=\"rId").append(i).append("\"/>");
                relations.append("<Relationship Id=\"rId").append(i).append("\" Type=\"")
                        .append("http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" ")
                        .append("Target=\"worksheets/sheet").append(i).append(".xml\"/>");
            }
            XlsxWriter.put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                    <Default Extension="xml" ContentType="application/xml"/>
                    <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                    <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                    """ + types + "</Types>");
            XlsxWriter.put(zip, "_rels/.rels", XlsxWriter.ROOT_RELATIONS);
            XlsxWriter.put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets>""" + list + "</sheets></workbook>");
            XlsxWriter.put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                    """ + relations + "</Relationships>");
            XlsxWriter.put(zip, "xl/styles.xml", XlsxWriter.STYLES);
            for (int i = 1; i <= sheets.size(); i++) {
                Sheet sheet = sheets.get(i - 1);
                sheet.end();
                zip.putNextEntry(new ZipEntry("xl/worksheets/sheet" + i + ".xml"));
                Files.copy(sheet.file, zip);
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    @Override
    public void close() {
        for (Sheet sheet : sheets) {
            try {
                sheet.out.close();
                Files.deleteIfExists(sheet.file);
            } catch (IOException e) {
                // Plik tymczasowy; system usunie go sam.
            }
        }
    }

    /** Arkusz uzupełniany wiersz po wierszu. */
    public static final class Sheet {

        private final String name;
        private final int columns;
        private final Path file;
        private final BufferedWriter out;
        private int rows;

        private Sheet(String name, List<XlsxWriter.Column> columns) throws IOException {
            this.name = name;
            this.columns = columns.size();
            this.file = Files.createTempFile("xlsx-sheet-", ".xml");
            this.out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
            out.write("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">\
                    <sheetViews><sheetView workbookViewId="0">\
                    <pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>""");
            for (int c = 1; c <= columns.size(); c++) {
                out.write("<col min=\"" + c + "\" max=\"" + c + "\" width=\"" + columns.get(c - 1).width()
                        + "\" customWidth=\"1\"/>");
            }
            out.write("</cols><sheetData>");
            row(columns.stream().map(column -> (Object) XlsxWriter.Cell.bold(column.header())).toArray());
        }

        public void row(Object... cells) {
            if (++rows > MAX_ROWS) {
                throw ApiException.badRequest("Arkusz „" + name + "” ma za dużo wierszy na jeden plik Excela. "
                        + "Porównaj krótszy okres.");
            }
            StringBuilder xml = new StringBuilder("<row r=\"").append(rows).append("\">");
            XlsxWriter.appendCells(xml, XlsxWriter.Row.of(cells), rows);
            try {
                out.write(xml.append("</row>").toString());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void end() throws IOException {
            out.write("</sheetData><autoFilter ref=\"A1:" + XlsxWriter.ref(columns - 1, rows) + "\"/></worksheet>");
            out.close();
        }
    }
}
