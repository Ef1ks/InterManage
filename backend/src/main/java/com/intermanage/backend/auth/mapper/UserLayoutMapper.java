package com.intermanage.backend.auth.mapper;

import org.mapstruct.Mapper;

import com.intermanage.backend.auth.dto.UserLayoutResponse;
import com.intermanage.backend.auth.entity.UserLayout;

@Mapper
public interface UserLayoutMapper {

    UserLayoutResponse toResponse(UserLayout layout);
}
