package com.example.demo.services;

import com.example.demo.model.SystemSettings;
import com.example.demo.repository.SystemSettingsRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class SystemSettingsService {

    private static final long CACHE_TTL_MS = 60_000L;

    @Autowired
    private SystemSettingsRepository repository;

    private volatile Map<String, String> cache;
    private volatile long cacheLoadedAt = 0L;

    private Map<String, String> loadCache() {
        Map<String, String> snapshot = cache;
        long now = System.currentTimeMillis();
        if (snapshot != null && (now - cacheLoadedAt) < CACHE_TTL_MS) {
            return snapshot;
        }
        synchronized (this) {
            now = System.currentTimeMillis();
            if (cache != null && (now - cacheLoadedAt) < CACHE_TTL_MS) {
                return cache;
            }
            Map<String, String> fresh = new HashMap<>();
            for (SystemSettings s : repository.findAll()) {
                fresh.put(s.getSettingKey(), s.getSettingValue());
            }
            cache = Collections.unmodifiableMap(fresh);
            cacheLoadedAt = System.currentTimeMillis();
            return cache;
        }
    }

    public String get(String key, String defaultValue) {
        return loadCache().getOrDefault(key, defaultValue);
    }

    public void set(String key, String value) {
        SystemSettings s = repository.findBySettingKey(key)
                .orElse(new SystemSettings(key, value));
        s.setSettingValue(value);
        repository.save(s);
        synchronized (this) {
            Map<String, String> updated = new HashMap<>(cache != null ? cache : Collections.emptyMap());
            updated.put(key, value);
            cache = Collections.unmodifiableMap(updated);
            cacheLoadedAt = System.currentTimeMillis();
        }
    }

    public Map<String, String> getAllAsMap() {
        return new HashMap<>(loadCache());
    }

    public void saveAll(Map<String, String> settings) {
        if (settings == null || settings.isEmpty()) return;
        Map<String, SystemSettings> existingByKey = new HashMap<>();
        for (SystemSettings s : repository.findAll()) {
            existingByKey.put(s.getSettingKey(), s);
        }
        List<SystemSettings> toSave = new ArrayList<>(settings.size());
        for (Map.Entry<String, String> entry : settings.entrySet()) {
            SystemSettings entity = existingByKey.get(entry.getKey());
            if (entity == null) {
                entity = new SystemSettings(entry.getKey(), entry.getValue());
            } else {
                entity.setSettingValue(entry.getValue());
            }
            toSave.add(entity);
        }
        repository.saveAll(toSave);
        synchronized (this) {
            Map<String, String> updated = new HashMap<>();
            for (SystemSettings s : existingByKey.values()) {
                updated.put(s.getSettingKey(), s.getSettingValue());
            }
            updated.putAll(settings);
            cache = Collections.unmodifiableMap(updated);
            cacheLoadedAt = System.currentTimeMillis();
        }
    }
}