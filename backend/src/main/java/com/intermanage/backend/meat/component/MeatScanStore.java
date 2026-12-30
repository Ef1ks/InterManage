package com.intermanage.backend.meat.component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.meat.entity.MeatDeliveryScan;
import com.intermanage.backend.meat.entity.MeatDeliveryScanPage;
import com.intermanage.backend.meat.repository.MeatDeliveryScanPageRepository;
import com.intermanage.backend.meat.repository.MeatDeliveryScanRepository;

/**
 * Pliki dokumentu WZ: jedno albo kilka zdjęć (kolejne strony jednego dokumentu). Pierwsza strona jest w samym skanie,
 * dalsze w {@link MeatDeliveryScanPage}.
 */
@Component
public class MeatScanStore {

    public static final int MAX_PAGES = 10;
    /** Wszystkie strony idą do modelu w jednym zapytaniu, więc razem mają ten sam limit co jeden plik. */
    private static final long MAX_TOTAL_BYTES = 15L * 1024 * 1024;

    private final MeatDeliveryScanRepository scans;
    private final MeatDeliveryScanPageRepository pages;

    public MeatScanStore(MeatDeliveryScanRepository scans, MeatDeliveryScanPageRepository pages) {
        this.scans = scans;
        this.pages = pages;
    }

    public record StoredFile(String fileName, String contentType, byte[] content) {
    }

    /** Sprawdza wysłane pliki (typ po pierwszych bajtach, liczba i rozmiar) w kolejności stron. */
    public static List<StoredFile> read(List<MultipartFile> files) {
        if (files.size() > MAX_PAGES) {
            throw ApiException.badRequest("Jeden dokument może mieć najwyżej " + MAX_PAGES + " zdjęć");
        }
        List<StoredFile> read = new ArrayList<>();
        long total = 0;
        for (MultipartFile file : files) {
            byte[] content = ScanFiles.content(file);
            String contentType = ScanFiles.contentType(content);
            if (contentType == null) {
                throw ApiException.badRequest("Wgraj zdjęcie (JPG, PNG, WEBP) albo PDF dokumentu");
            }
            total += content.length;
            read.add(new StoredFile(ScanFiles.fileName(file, contentType), contentType, content));
        }
        if (total > MAX_TOTAL_BYTES) {
            throw ApiException.badRequest("Zdjęcia jednego dokumentu są razem za duże (najwyżej 15 MB)");
        }
        return read;
    }

    /** Zapis w transakcji wywołującego. */
    public MeatDeliveryScan save(UUID storeId, List<StoredFile> files, AppUser by) {
        StoredFile first = files.getFirst();
        MeatDeliveryScan scan = scans.save(new MeatDeliveryScan(storeId, first.fileName(), first.contentType(),
                first.content(), files.size(), by));
        for (int i = 1; i < files.size(); i++) {
            StoredFile file = files.get(i);
            pages.save(new MeatDeliveryScanPage(scan, i + 1, file.fileName(), file.contentType(), file.content()));
        }
        return scan;
    }

    /** Wszystkie strony po kolei, z treścią. */
    public List<StoredFile> files(MeatDeliveryScan scan) {
        List<StoredFile> files = new ArrayList<>();
        files.add(new StoredFile(scan.getFileName(), scan.getContentType(), scan.getContent()));
        if (scan.getPageCount() > 1) {
            pages.findPages(scan.getId()).forEach(page -> files.add(
                    new StoredFile(page.getFileName(), page.getContentType(), page.getContent())));
        }
        return files;
    }

    /** Strona od 1. */
    public StoredFile file(MeatDeliveryScan scan, int page) {
        if (page == 1) {
            return new StoredFile(scan.getFileName(), scan.getContentType(), scan.getContent());
        }
        return pages.findPage(scan.getId(), page)
                .map(found -> new StoredFile(found.getFileName(), found.getContentType(), found.getContent()))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono strony dokumentu"));
    }

    /** Typy plików wszystkich stron po kolei; bez skanu pusta lista. */
    public List<String> pageTypes(MeatDeliveryScan scan) {
        if (scan == null) {
            return List.of();
        }
        List<String> types = new ArrayList<>();
        types.add(scan.getContentType());
        if (scan.getPageCount() > 1) {
            types.addAll(pages.findContentTypes(scan.getId()));
        }
        return types;
    }
}
