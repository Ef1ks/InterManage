package com.intermanage.backend.sales.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.sales.component.SupplierTaskSheet;
import com.intermanage.backend.sales.dto.SupplierTaskAnswerRequest;
import com.intermanage.backend.sales.dto.SupplierTaskAnswerResponse;
import com.intermanage.backend.sales.dto.SupplierTaskListResponse;
import com.intermanage.backend.sales.entity.SupplierTask;
import com.intermanage.backend.sales.entity.SupplierTaskAnswer;
import com.intermanage.backend.sales.entity.SupplierTaskList;
import com.intermanage.backend.sales.mapper.SupplierTaskMapper;
import com.intermanage.backend.sales.repository.SupplierTaskAnswerRepository;
import com.intermanage.backend.sales.repository.SupplierTaskListRepository;
import com.intermanage.backend.sales.repository.SupplierTaskRepository;

/**
 * Lista zadań dostawców (wgrywa właściciel, wspólna dla sklepów) i zapamiętane odpowiedzi, do którego zadania doliczyć
 * nomenklaturę spoza listy. Usuwanie to znacznik; po usunięciu nowej listy obowiązuje poprzednia.
 */
@Service
public class SupplierTaskService {

    private final SupplierTaskListRepository lists;
    private final SupplierTaskRepository tasks;
    private final SupplierTaskAnswerRepository answers;
    private final AppUserRepository users;
    private final SupplierTaskSheet sheet;
    private final SupplierTaskMapper mapper;

    public SupplierTaskService(SupplierTaskListRepository lists, SupplierTaskRepository tasks,
            SupplierTaskAnswerRepository answers, AppUserRepository users, SupplierTaskSheet sheet,
            SupplierTaskMapper mapper) {
        this.lists = lists;
        this.tasks = tasks;
        this.answers = answers;
        this.users = users;
        this.sheet = sheet;
        this.mapper = mapper;
    }

    /** Obowiązująca lista albo {@code null}, gdy żadnej jeszcze nie wgrano. */
    @Transactional(readOnly = true)
    public SupplierTaskListResponse current() {
        return lists.findFirstByDeletedAtIsNullOrderByCreatedAtDesc()
                .map(list -> mapper.toResponse(list, tasks.findByListIdOrderByPosition(list.getId()), List.of()))
                .orElse(null);
    }

    /** Wiersze obowiązującej listy; puste, gdy żadnej jeszcze nie wgrano. */
    @Transactional(readOnly = true)
    public List<SupplierTask> currentTasks() {
        return lists.findFirstByDeletedAtIsNullOrderByCreatedAtDesc()
                .map(list -> tasks.findByListIdOrderByPosition(list.getId())).orElse(List.of());
    }

    @Transactional
    public SupplierTaskListResponse upload(MultipartFile file, UUID userId) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("Wybierz plik Excela");
        }
        SupplierTaskSheet.Sheet parsed;
        try {
            parsed = sheet.parse(file.getBytes());
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać pliku");
        }
        String name = file.getOriginalFilename() == null ? "lista.xlsx" : file.getOriginalFilename();
        SupplierTaskList list = lists.saveAndFlush(
                new SupplierTaskList(name.substring(0, Math.min(255, name.length())), user(userId)));
        List<SupplierTask> rows = new ArrayList<>();
        for (SupplierTaskSheet.Row row : parsed.rows()) {
            rows.add(new SupplierTask(list, rows.size(), row.regionCode(), row.taskName(), row.supplierNumber(),
                    row.supplierName(), row.nip()));
        }
        tasks.saveAllAndFlush(rows);
        return mapper.toResponse(list, rows, parsed.skipped());
    }

    @Transactional
    public void delete(UUID id, UUID userId) {
        SupplierTaskList list = list(id);
        if (list.getDeletedAt() == null) {
            list.markDeleted(user(userId));
        }
    }

    @Transactional
    public void restore(UUID id) {
        list(id).restore();
    }

    @Transactional(readOnly = true)
    public List<SupplierTaskAnswerResponse> answers() {
        return answers.findActive().stream().map(mapper::toResponse).toList();
    }

    /** Nowa odpowiedź dla tej samej pary NIP + kod zastępuje poprzednią (znacznik). */
    @Transactional
    public void saveAnswers(List<SupplierTaskAnswerRequest> requests, UUID userId) {
        List<SupplierTask> current = currentTasks();
        for (SupplierTaskAnswerRequest request : requests) {
            boolean known = request.taskName() == null || current.stream().anyMatch(task ->
                    task.getNip().equals(request.nip()) && task.getSupplierNumber().equals(request.supplierNumber())
                            && task.getTaskName().equals(request.taskName()));
            if (!known) {
                throw ApiException.badRequest("Na liście nie ma już zadania wybranego dla " + request.supplierName());
            }
        }
        AppUser user = user(userId);
        List<String> keys = requests.stream().map(request -> request.nip() + "|" + request.code()).toList();
        answers.findActiveByNips(requests.stream().map(SupplierTaskAnswerRequest::nip).distinct().toList()).stream()
                .filter(old -> keys.contains(old.getNip() + "|" + old.getCode()))
                .forEach(old -> old.markDeleted(user));
        // Unikalny indeks aktywnych par: znaczniki muszą trafić do bazy przed nowymi wierszami.
        answers.flush();
        answers.saveAllAndFlush(requests.stream()
                .map(request -> new SupplierTaskAnswer(request.nip(), request.supplierName().strip(), request.code(),
                        request.supplierNumber(), request.taskName(), user))
                .toList());
    }

    @Transactional
    public void deleteAnswer(UUID id, UUID userId) {
        SupplierTaskAnswer answer = answer(id);
        if (answer.getDeletedAt() == null) {
            answer.markDeleted(user(userId));
        }
    }

    @Transactional
    public void restoreAnswer(UUID id) {
        SupplierTaskAnswer answer = answer(id);
        if (answer.getDeletedAt() == null) {
            return;
        }
        if (answers.findActiveByNips(List.of(answer.getNip())).stream()
                .anyMatch(other -> other.getCode().equals(answer.getCode()))) {
            throw ApiException.conflict("Ten dostawca ma już nowszą odpowiedź dla tej nomenklatury");
        }
        answer.restore();
    }

    private SupplierTaskList list(UUID id) {
        return lists.findById(id).orElseThrow(() -> ApiException.notFound("Nie znaleziono listy"));
    }

    private SupplierTaskAnswer answer(UUID id) {
        return answers.findById(id).orElseThrow(() -> ApiException.notFound("Nie znaleziono odpowiedzi"));
    }

    private AppUser user(UUID userId) {
        return userId != null ? users.getReferenceById(userId) : null;
    }
}
