package com.intermanage.backend.agent.dto;

/** Prośba o AnyDeska przyjęta: ID AnyDeska komputera ({@code null} = poznamy je po uruchomieniu AnyDeska). */
public record RemoteHelpResponse(String anydeskId) {
}
