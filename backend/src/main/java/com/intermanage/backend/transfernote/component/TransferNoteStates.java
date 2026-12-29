package com.intermanage.backend.transfernote.component;

import org.springframework.stereotype.Component;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.transfernote.entity.TransferNote;

/** Stan MM z aplikacji: szkic, w kolejce, na komputerze, w Mercalys, makro stanęło, anulowana. */
@Component
public class TransferNoteStates {

    public static final String DONE = "DONE";

    private final AgentMacroService macros;

    public TransferNoteStates(AgentMacroService macros) {
        this.macros = macros;
    }

    public AgentMacroApi.Job job(TransferNote note) {
        return note.getMacroJobId() == null ? null : macros.peek(note.getStoreId(), note.getMacroJobId());
    }

    public String of(TransferNote note) {
        return of(note, job(note));
    }

    public boolean done(TransferNote note) {
        return of(note).equals(DONE);
    }

    /** „Wprowadzone ręcznie” i dokument w raporcie rozstrzygają: MM jest w Mercalys, choćby plik wczytano ręcznie. */
    public String of(TransferNote note, AgentMacroApi.Job job) {
        if (note.getEnteredAt() != null) {
            return note.getCancelledAt() == null ? DONE : "CANCELLED";
        }
        if (note.getDocumentId() != null) {
            return DONE;
        }
        if (job != null && job.finishedAt() == null) {
            return job.status().equals(AgentMacroStatus.RUNNING.name()) ? "RUNNING" : "WAITING";
        }
        if (job != null && job.status().equals(AgentMacroStatus.DONE.name())) {
            return DONE;
        }
        if (note.getCancelledAt() != null) {
            return "CANCELLED";
        }
        if (note.getApprovedAt() == null) {
            return "DRAFT";
        }
        // Przyjęcie, na którym nic nie przyszło, nie ma czego wprowadzać: skończone bez pliku i makra.
        if (note.getFileName() == null) {
            return DONE;
        }
        return job == null && note.getFailure() == null ? "WAITING" : "FAILED";
    }
}
