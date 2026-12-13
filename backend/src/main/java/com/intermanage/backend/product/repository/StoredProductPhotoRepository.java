package com.intermanage.backend.product.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.product.entity.StoredProductPhoto;

public interface StoredProductPhotoRepository extends JpaRepository<StoredProductPhoto, String> {
}
