package com.example.demo.services;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import com.example.demo.model.AdminUser;
import com.example.demo.repository.AdminUserRepository;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        AdminUser admin = adminUserRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("Admin not found with email: " + email));

        if (admin.getPassword() == null || admin.getPassword().isBlank()) {
            throw new UsernameNotFoundException("Account has no valid credentials: " + email);
        }

        String rawRole = (admin.getRole() != null && !admin.getRole().isBlank())
                ? admin.getRole().trim()
                : "USER";
        if (rawRole.toUpperCase().startsWith("ROLE_")) {
            rawRole = rawRole.substring(5);
        }

        boolean disabled = "Archived".equalsIgnoreCase(admin.getEmpstatus())
                || "TANOD".equalsIgnoreCase(rawRole);

        return User.withUsername(admin.getEmail())
                   .password(admin.getPassword())
                   .roles(rawRole)
                   .disabled(disabled)
                   .build();
    }
}