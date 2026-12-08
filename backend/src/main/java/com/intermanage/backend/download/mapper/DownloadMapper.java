package com.intermanage.backend.download.mapper;

import java.util.List;
import java.util.UUID;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.download.dto.DownloadResponse;
import com.intermanage.backend.download.entity.Download;
import com.intermanage.backend.download.entity.DownloadFileChange;
import com.intermanage.backend.download.dto.ShortcutResponse;
import com.intermanage.backend.download.repository.DownloadFileRepository;
import com.intermanage.backend.download.repository.DownloadShortcutRepository;

@Mapper
public interface DownloadMapper {

    @Mapping(target = "id", source = "download.id")
    @Mapping(target = "title", source = "download.title")
    @Mapping(target = "description", source = "download.description")
    @Mapping(target = "file", source = "file")
    @Mapping(target = "newVersion", source = "newVersion")
    @Mapping(target = "agentPackage", source = "download.agentPackage")
    @Mapping(target = "iconId", source = "iconId")
    DownloadResponse toResponse(Download download, DownloadResponse.FileInfo file, boolean newVersion, UUID iconId);

    @Mapping(target = "changes", source = "changes")
    DownloadResponse.FileInfo toFileInfo(DownloadFileRepository.Summary file, List<DownloadFileChange> changes);

    DownloadResponse.Change toChange(DownloadFileChange change);

    @Mapping(target = "fileName", expression = "java(shortcut.getName() + \".lnk\")")
    ShortcutResponse toShortcut(DownloadShortcutRepository.Summary shortcut);
}
