package com.intermanage.backend.intake.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.intake.component.TemperatureRegisterPdf;
import com.intermanage.backend.intake.dto.DeliveryCategoryRequest;
import com.intermanage.backend.intake.dto.DeliveryPage;
import com.intermanage.backend.intake.dto.DeliveryPhotoResponse;
import com.intermanage.backend.intake.dto.DeliveryRequest;
import com.intermanage.backend.intake.dto.DeliveryResponse;
import com.intermanage.backend.intake.dto.DeliveryScanResponse;
import com.intermanage.backend.intake.dto.PhotoRotationRequest;
import com.intermanage.backend.intake.entity.DeliveryKind;
import com.intermanage.backend.intake.entity.DeliveryPhotoKind;
import com.intermanage.backend.intake.service.DeliveryEntryService;
import com.intermanage.backend.intake.service.DeliveryIntakeService;

import jakarta.validation.Valid;

/**
 * Przyjęcie dostaw ({@code DELIVERY_INTAKE}): VIEW zgłasza dostawy z telefonu i widzi listę oraz rejestr temperatur,
 * EDIT potwierdza i anuluje.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/deliveries")
public class DeliveryIntakeController {

    private static final String STORE = " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String VIEW = "hasAuthority('DELIVERY_INTAKE:VIEW')" + STORE;
    private static final String EDIT = "hasAuthority('DELIVERY_INTAKE:EDIT')" + STORE;

    private final DeliveryIntakeService service;
    private final DeliveryEntryService entries;
    private final TemperatureRegisterPdf pdf;
    private final AppUserRepository users;

    public DeliveryIntakeController(DeliveryIntakeService service, DeliveryEntryService entries,
            TemperatureRegisterPdf pdf, AppUserRepository users) {
        this.service = service;
        this.entries = entries;
        this.pdf = pdf;
        this.users = users;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<DeliveryResponse> list(@PathVariable UUID storeId, @RequestParam(required = false) Integer days,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.list(storeId, days, principal);
    }

    /**
     * Lista „Nowe dostawy” po stronach z filtrami: {@code view} NEW, OPEN, ENTERED, COST, FREE, BASE, CANCELLED;
     * {@code stage} tylko w OPEN (WAITING_INVOICE, READY, PREVIEW, IN_PROGRESS, PROBLEM).
     */
    @GetMapping("/page")
    @PreAuthorize(VIEW)
    public DeliveryPage page(@PathVariable UUID storeId, @RequestParam(defaultValue = "NEW") String view,
            @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) String query,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) DeliveryKind kind,
            @RequestParam(defaultValue = "false") boolean discrepancy,
            @RequestParam(defaultValue = "false") boolean temperatureAlert,
            @RequestParam(required = false) String stage,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.page(storeId, new DeliveryIntakeService.ListFilter(view, query, from, to, kind, discrepancy,
                temperatureAlert, stage), page, principal);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    public DeliveryResponse get(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.get(storeId, id, principal);
    }

    /** Zdjęcie dokumentu z odczytem dostawcy przez AI. */
    @PostMapping("/scan")
    @PreAuthorize(VIEW)
    public DeliveryScanResponse scan(@PathVariable UUID storeId, @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.scan(storeId, file, principal.getId());
    }

    /** Zdjęcie palety ({@code PALLET}) albo otwartej paczki ({@code PARCEL}). */
    @PostMapping("/photos")
    @PreAuthorize(VIEW)
    public DeliveryPhotoResponse photo(@PathVariable UUID storeId, @RequestParam("file") MultipartFile file,
            @RequestParam DeliveryPhotoKind kind, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.photo(storeId, file, kind, principal.getId());
    }

    @PostMapping
    @PreAuthorize(VIEW)
    public DeliveryResponse submit(@PathVariable UUID storeId, @Valid @RequestBody DeliveryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.submit(storeId, request, principal);
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize(EDIT)
    public DeliveryResponse confirm(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.confirm(storeId, id, principal);
    }

    /** Przeniesienie do innej kategorii; rozpoczęty podgląd wprowadzania znika, a dostawa w trakcie zapisu daje 409. */
    @PutMapping("/{id}/category")
    @PreAuthorize(EDIT)
    public DeliveryResponse category(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody DeliveryCategoryRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        if (!service.changesCategory(storeId, id, request.category())) {
            return service.get(storeId, id, principal);
        }
        entries.reset(storeId, id, principal.getId());
        return service.categorize(storeId, id, request.category(), principal);
    }

    /** Anulowanie (usunięcie z „Przywróć”); dostawa w trakcie wprowadzania traci je całe, wprowadzona zostaje (409). */
    @PostMapping("/{id}/cancel")
    @PreAuthorize(EDIT)
    public DeliveryResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.testStore(storeId);
        entries.reset(storeId, id, principal.getId());
        return service.cancel(storeId, id, principal);
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public DeliveryResponse restore(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restore(storeId, id, principal);
    }

    /**
     * Zdjęcie dostawy do pokazania: z prywatnego R2 przekierowanie na podpisany adres, z bazy sam obraz (typ rozpoznany
     * po bajtach, {@code nosniff}).
     */
    @GetMapping("/photos/{photoId}")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> photoFile(@PathVariable UUID storeId, @PathVariable UUID photoId) {
        DeliveryIntakeService.StoredPhoto photo = service.photoFile(storeId, photoId);
        if (photo.redirectUrl() != null) {
            return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, photo.redirectUrl())
                    .header(HttpHeaders.CACHE_CONTROL, "private, max-age=600").build();
        }
        return ResponseEntity.ok().header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .contentType(MediaType.parseMediaType(photo.contentType())).body(photo.content());
    }

    /** Obrót zdjęcia zapisany dla wszystkich; robi go też osoba, która tylko przegląda dostawy. */
    @PutMapping("/photos/{photoId}/rotation")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rotatePhoto(@PathVariable UUID storeId, @PathVariable UUID photoId,
            @Valid @RequestBody PhotoRotationRequest request) {
        service.rotatePhoto(storeId, photoId, request.rotation());
    }

    @GetMapping("/temperatures")
    @PreAuthorize(VIEW)
    public List<DeliveryResponse> temperatures(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.temperatures(storeId, from, to, principal);
    }

    @GetMapping(value = "/temperatures/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> temperaturesPdf(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        byte[] file = pdf.pdf(service.testStore(storeId), from, to, service.withTemperatures(storeId, from, to),
                users.findById(principal.getId()).map(user -> user.getDisplayName()).orElse(null));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"rejestr-temperatur-" + from + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF).body(file);
    }
}
