package com.example.demo.services;

import com.example.demo.model.Facilities;
import com.example.demo.repository.FacilitiesRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class FacilitiesService {

    @Autowired
    private FacilitiesRepository repository;

    public List<Facilities> getAllFacilities() {
        return repository.findAll();
    }

    public Facilities getFacilityById(Long id) {
        return repository.findById(id).orElse(null);
    }

    public List<Facilities> getByFacilityType(String type) {
        return repository.findByFacilityType(type);
    }

    public Map<String, Long> countAllByFacilityType() {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : repository.countGroupedByFacilityType()) {
            if (row[0] != null && row[1] != null) {
                counts.put(row[0].toString(), ((Number) row[1]).longValue());
            }
        }
        return counts;
    }
    
    public Facilities saveFacility(Facilities facility) {
        return repository.save(facility);
    }
    
    public void deleteFacility(Long id) {
        repository.deleteById(id);
    }
}