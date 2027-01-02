package com.intermanage.backend.auth.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.dto.PermissionCategoryResponse;
import com.intermanage.backend.auth.service.PermissionModuleService;

@RestController
@RequestMapping("/api/permission-categories")
public class PermissionCategoryController {

    private final PermissionModuleService modules;

    public PermissionCategoryController(PermissionModuleService modules) {
        this.modules = modules;
    }

    @GetMapping
    public List<PermissionCategoryResponse> list() {
        return modules.modules();
    }
}
