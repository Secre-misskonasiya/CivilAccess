package com.example.demo.services;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import com.example.demo.dto.AdminUserDTO;
import com.example.demo.model.AdminUser;
import com.example.demo.repository.AdminUserRepository;

@Service
public class AdminUserServices {

    @Autowired
    private AdminUserRepository adminUserRepository;

    // 1. Fetch and Map to DTO for the Table
    public List<AdminUserDTO> getAllAdminsForTable() {
            return adminUserRepository.findAllAdminsOptimized();
    }

    public List<Object[]> getAllUniquenessFields() {
        return adminUserRepository.findAllUniquenessFields();
    }

    // 2. Helper methods for Controller validation lists
    public List<String> extractEmails(List<AdminUserDTO> dtos) {
        return dtos.stream().map(AdminUserDTO::email).toList();
    }

    public List<String> extractUsernames(List<AdminUserDTO> dtos) {
        return dtos.stream().map(AdminUserDTO::username).toList();
    }

    public List<String> extractPhoneNumbers(List<AdminUserDTO> dtos) {
        return dtos.stream().map(AdminUserDTO::phoneNumber).toList();
    }

    // 3. Existing logic for saving and validation
    public AdminUser saveAdmin(AdminUser admin) {
        if (admin.getId() == null && (admin.getEmployeeId() == null || 
            admin.getEmployeeId().trim().isEmpty() || 
            admin.getEmployeeId().equals("Auto-generated"))) {
            admin.setEmployeeId(null);
        }   
        AdminUser saved = adminUserRepository.save(admin);
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs != null && saved.getEmail() != null) {
            attrs.setAttribute("__cachedAdmin:" + saved.getEmail().toLowerCase(), saved, RequestAttributes.SCOPE_REQUEST);
        }
        return saved;
    }

    public boolean existsByEmail(String email) {
        return adminUserRepository.existsByEmailIgnoreCase(email);
    }

    public boolean existsByUsername(String username) {
        return adminUserRepository.existsByUsername(username);
    }

    // 4. Standard CRUD methods
    public AdminUser getAdminById(@NonNull Long id) { 
        return adminUserRepository.findById(id).orElse(null); 
    }
    
    public List<AdminUser> getAllAdmins() { 
        return adminUserRepository.findAll(); 
    }
    
    public void deleteAdmin(@NonNull Long id) { 
        adminUserRepository.deleteById(id); 
    }
    
    public AdminUser getAdminByEmail(String email) {
        if (email == null) return null;
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        String cacheKey = "__cachedAdmin:" + email.toLowerCase();
        if (attrs != null) {
            Object cached = attrs.getAttribute(cacheKey, RequestAttributes.SCOPE_REQUEST);
            if (cached instanceof AdminUser cachedAdmin) {
                return cachedAdmin;
            }
        }
        AdminUser admin = adminUserRepository.findByEmailIgnoreCase(email).orElse(null);
        if (attrs != null && admin != null) {
            attrs.setAttribute(cacheKey, admin, RequestAttributes.SCOPE_REQUEST);
        }
        return admin;
    }
}