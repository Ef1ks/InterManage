package com.intermanage.backend.admin.dto;

/** Po haśle: {@code CODE} = podaj kod z aplikacji, {@code ENROLL} = najpierw połącz aplikację (pierwsze logowanie). */
public record AdminLoginResponse(Step next) {

    public enum Step {
        CODE,
        ENROLL
    }
}
