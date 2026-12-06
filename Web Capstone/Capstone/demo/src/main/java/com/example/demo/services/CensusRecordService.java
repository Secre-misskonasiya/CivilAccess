package com.example.demo.services;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Service;

import com.example.demo.dto.CensusRecordDTO;
import com.example.demo.dto.CensusView;
import com.example.demo.model.CensusRecord;
import com.example.demo.repository.CensusRecordRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import jakarta.transaction.Transactional;

@Service
public class CensusRecordService {

    @Autowired
    private CensusRecordRepository censusRepo;

    // ── Read ──────────────────────────────────────────────────────

    public List<CensusRecordDTO> getAllActiveForTable() {
        return censusRepo.findAllActiveOptimized();
    }

    public List<CensusRecordDTO> getAllArchivedForTable() {
        return censusRepo.findAllArchivedOptimized();
    }

    public CensusRecord getById(@NonNull Long id) {
        return censusRepo.findById(id).orElse(null);
    }

    /** Returns CensusView projections — no full entity load. */
    public List<CensusView> search(String query) {
        return censusRepo.searchActive(query == null ? "" : query.trim());
    }

    public List<CensusRecordDTO> filterByStatus(String status) {
        return censusRepo.findAllActiveOptimized().stream()
            .filter(dto -> status.equalsIgnoreCase(dto.getCensusStatus()))
            .collect(Collectors.toList());
    }

    // ── Validation helpers ────────────────────────────────────────

    public List<String> getAllMobileNumbers() {
        return censusRepo.findAllMobileNumbers();
    }

    public List<String> extractMobileNumbers(List<CensusRecordDTO> dtos) {
        return dtos.stream()
            .map(CensusRecordDTO::getMobile)
            .filter(m -> m != null && !m.isBlank())
            .collect(Collectors.toList());
    }

    public List<CensusRecordDTO> getHouseholdMembers(String householdId) {
        if (householdId == null || householdId.isBlank()) return List.of();
        return censusRepo.findByHouseholdId(householdId);
    }
    /**
     * Serializes active + archived DTOs to JSON for the Thymeleaf
     * censusJson model attribute (client-side seed).
     * Dates are written as ISO strings ("2003-03-02"), not arrays.
     */
    public String buildCensusJson(List<CensusRecordDTO> active,
                                  List<CensusRecordDTO> archived) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            mapper.registerModule(new JavaTimeModule());
            mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            List<CensusRecordDTO> all = new ArrayList<>(active);
            all.addAll(archived);
            return mapper.writeValueAsString(all);
        } catch (Exception e) {
            return "[]";
        }
    }

    public String generateNewHouseholdId() {
        String max = censusRepo.findMaxHouseholdId();
        if (max == null) return "HH-0001";
        int num = Integer.parseInt(max.substring(3)) + 1;
        return String.format("HH-%04d", num);
    }

    // ── Write ─────────────────────────────────────────────────────

    // CensusRecordService.save() — generate it before saving
    @Transactional
    public CensusRecord save(@NonNull CensusRecord record) {
        if (record.getId() != null) {
            CensusRecord existing = censusRepo.findById(record.getId()).orElse(null);
            if (existing != null) {
                // Merge submitted form fields onto the existing entity so omitted columns
                // (governmentIdUrl, selfieWithIdUrl, birthCertificate, lastMenstrualPeriod,
                // familyPlanningMethod, disability flags, recordId, etc.) are never wiped.
                existing.setFirstName(record.getFirstName());
                existing.setMiddleName(record.getMiddleName());
                existing.setLastName(record.getLastName());
                existing.setSuffix(record.getSuffix());
                existing.setDateOfBirth(record.getDateOfBirth());
                existing.setNationality(record.getNationality());
                existing.setPlaceOfBirth(record.getPlaceOfBirth());
                existing.setGender(record.getGender());
                existing.setCivilStatus(record.getCivilStatus());
                existing.setReligion(record.getReligion());
                existing.setBloodType(record.getBloodType());
                existing.setMobile(record.getMobile());
                existing.setAddress(record.getAddress());
                existing.setIdType(record.getIdType());

                if (record.getAccountStatus() != null && !record.getAccountStatus().isBlank()) {
                    existing.setAccountStatus(record.getAccountStatus());
                }
                if (record.getCensusStatus() != null && !record.getCensusStatus().isBlank()) {
                    existing.setCensusStatus(record.getCensusStatus());
                }
                if (record.getHouseholdId() != null && !record.getHouseholdId().isBlank()) {
                    existing.setHouseholdId(record.getHouseholdId());
                } else if (existing.getHouseholdId() == null || existing.getHouseholdId().isBlank()) {
                    existing.setHouseholdId(generateNewHouseholdId());
                }

                existing.setHouseholdRelation(record.getHouseholdRelation());
                existing.setHomeOwnership(record.getHomeOwnership());
                existing.setHoaMembership(record.getHoaMembership());
                existing.setDwellingType(record.getDwellingType());
                if (record.getHouseholdMemberCount() != null) {
                    existing.setHouseholdMemberCount(record.getHouseholdMemberCount());
                }
                if (record.getHouseholdMemberNames() != null) {
                    existing.setHouseholdMemberNames(record.getHouseholdMemberNames());
                }

                existing.setEducationalAttainment(record.getEducationalAttainment());
                existing.setOccupation(record.getOccupation());
                existing.setEmploymentStatus(record.getEmploymentStatus());
                existing.setMonthlyIncomeRange(record.getMonthlyIncomeRange());

                existing.setSeniorCitizen(Boolean.TRUE.equals(record.isSeniorCitizen()));
                existing.setPwd(Boolean.TRUE.equals(record.isPwd()));
                existing.setSoloParent(Boolean.TRUE.equals(record.isSoloParent()));
                existing.setIndigenousPeople(Boolean.TRUE.equals(record.isIndigenousPeople()));
                existing.setRegisteredVoter(Boolean.TRUE.equals(record.isRegisteredVoter()));
                existing.set4psBeneficiary(Boolean.TRUE.equals(record.is4psBeneficiary()));
                existing.setPrecinctNumber(record.getPrecinctNumber());

                existing.setMedicalHistory(record.getMedicalHistory());
                existing.setPhilhealthId(record.getPhilhealthId());
                existing.setPhilhealthCategory(record.getPhilhealthCategory());
                existing.setBloodPressureHistory(record.getBloodPressureHistory());
                existing.setEvacuationPriority(record.getEvacuationPriority());
                existing.setVaccCovid19(record.getVaccCovid19());
                existing.setVaccInfluenza(record.getVaccInfluenza());
                existing.setVaccHpv(record.getVaccHpv());

                if (record.getLatitude() != null) {
                    existing.setLatitude(record.getLatitude());
                }
                if (record.getLongitude() != null) {
                    existing.setLongitude(record.getLongitude());
                }

                existing.setEmergencyContactName(record.getEmergencyContactName());
                existing.setEmergencyContactNumber(record.getEmergencyContactNumber());
                existing.setEmergencyContactRelation(record.getEmergencyContactRelation());

                // Only overwrite omitted proof/health/disability fields if explicitly provided
                if (record.getGovernmentIdUrl() != null && !record.getGovernmentIdUrl().isBlank()) {
                    existing.setGovernmentIdUrl(record.getGovernmentIdUrl());
                }
                if (record.getSelfieWithIdUrl() != null && !record.getSelfieWithIdUrl().isBlank()) {
                    existing.setSelfieWithIdUrl(record.getSelfieWithIdUrl());
                }
                if (record.getBirthCertificate() != null && !record.getBirthCertificate().isBlank()) {
                    existing.setBirthCertificate(record.getBirthCertificate());
                }
                if (record.getLastMenstrualPeriod() != null) {
                    existing.setLastMenstrualPeriod(record.getLastMenstrualPeriod());
                }
                if (record.getFamilyPlanningMethod() != null && !record.getFamilyPlanningMethod().isBlank()) {
                    existing.setFamilyPlanningMethod(record.getFamilyPlanningMethod());
                }
                if (Boolean.TRUE.equals(record.isDisabilityVisual())) {
                    existing.setDisabilityVisual(true);
                }
                if (Boolean.TRUE.equals(record.isDisabilityHearing())) {
                    existing.setDisabilityHearing(true);
                }
                if (Boolean.TRUE.equals(record.isDisabilityPsychosocial())) {
                    existing.setDisabilityPsychosocial(true);
                }
                if (Boolean.TRUE.equals(record.isDisabilityOrthopedic())) {
                    existing.setDisabilityOrthopedic(true);
                }
                if (Boolean.TRUE.equals(record.isDisabilityIntellectual())) {
                    existing.setDisabilityIntellectual(true);
                }

                existing.setCensusStatus(deriveStatus(existing));
                return censusRepo.save(existing);
            }
        }

        if (record.getRecordId() == null || record.getRecordId().isBlank()) {
            record.setRecordId("2026-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        }
        if (record.getHouseholdId() == null || record.getHouseholdId().isBlank()) {
            record.setHouseholdId(generateNewHouseholdId());
        }
        record.setCensusStatus(deriveStatus(record));
        return censusRepo.save(record);
    }

    @Transactional
    public void archive(@NonNull Long id) {
        censusRepo.archiveById(id);
    }

    @Transactional
    public void restore(@NonNull Long id) {
        censusRepo.restoreById(id);
    }

    // ── Business logic ────────────────────────────────────────────

    /**
     * Computes census status from record data.
     *
     * FLAGGED is the one manual/sticky exception: if the incoming record already
     * carries FLAGGED (i.e. staff explicitly flagged it via the UI, or it was
     * already flagged and this save didn't touch that), it stays FLAGGED
     * regardless of field completeness. Everything else (COMPLETE / INCOMPLETE /
     * PENDING) is fully derived — the client cannot override it.
     */
    private String deriveStatus(CensusRecord r) {
        if ("FLAGGED".equalsIgnoreCase(r.getCensusStatus()))     return "FLAGGED";
        if ("flagged".equalsIgnoreCase(r.getAccountStatus()))    return "FLAGGED";
        if ("unverified".equalsIgnoreCase(r.getAccountStatus())) return "INCOMPLETE";

        boolean s1 = r.getFirstName()   != null && !r.getFirstName().isBlank()
                  && r.getLastName()    != null && !r.getLastName().isBlank()
                  && r.getDateOfBirth() != null
                  && r.getAddress()     != null && !r.getAddress().isBlank();

        boolean s2 = r.getHouseholdRelation() != null && !r.getHouseholdRelation().isBlank()
                  && r.getHomeOwnership()      != null && !r.getHomeOwnership().isBlank();

        boolean s3 = r.getEmergencyContactName()    != null && !r.getEmergencyContactName().isBlank()
                  && r.getEmergencyContactNumber()  != null && !r.getEmergencyContactNumber().isBlank();

        if (s1 && s2 && s3) return "COMPLETE";
        if (s1)             return "INCOMPLETE";
        return "PENDING";
    }

    public int sectionsComplete(@NonNull CensusRecord r) {
        boolean s1 = r.getFirstName() != null && r.getDateOfBirth() != null && r.getAddress() != null;
        boolean s2 = r.getHouseholdRelation() != null && r.getHomeOwnership() != null;
        boolean s3 = r.getEmergencyContactName() != null && r.getEmergencyContactNumber() != null;
        if (s1 && s2 && s3) return 3;
        if (s1 && s2)       return 2;
        if (s1)             return 1;
        return 0;
    }
    
    public String getDemographicSummary() {
    try {
        List<CensusRecord> all = censusRepo.findAll();
        
        long totalResidents = all.size();
        
        if (totalResidents == 0) {
            return "CENSUS STATUS: No census records collected yet. " +
                   "The barangay needs a census to gather demographic data. " +
                   "Suggest a Community Census Drive as the first program.";
        }
        
        long male = all.stream().filter(r -> r != null && "Male".equalsIgnoreCase(r.getGender())).count();
        long female = all.stream().filter(r -> r != null && "Female".equalsIgnoreCase(r.getGender())).count();
        long seniors = all.stream().filter(r -> r != null && r.isSeniorCitizen() != null && r.isSeniorCitizen()).count();
        long pwd = all.stream().filter(r -> r != null && r.isPwd() != null && r.isPwd()).count();
        long soloParents = all.stream().filter(r -> r != null && r.isSoloParent() != null && r.isSoloParent()).count();
        long students = all.stream()
            .filter(r -> r != null && r.getOccupation() != null && r.getOccupation().toLowerCase().contains("student"))
            .count();
        long unemployed = all.stream()
            .filter(r -> r != null && "Unemployed".equalsIgnoreCase(r.getEmploymentStatus()))
            .count();
        long fourPs = all.stream().filter(r -> r != null && r.is4psBeneficiary() != null && r.is4psBeneficiary()).count();
        long withMedicalHistory = all.stream()
            .filter(r -> r != null && r.getMedicalHistory() != null && !r.getMedicalHistory().isEmpty())
            .count();
        
        StringBuilder sb = new StringBuilder();
        sb.append("BARANGAY SAN SEBASTIAN COMMUNITY PROFILE (REAL DATA - ").append(totalResidents).append(" residents):\n");
        sb.append("- Total Residents: ").append(totalResidents).append("\n");
        sb.append("- Male: ").append(male).append(" | Female: ").append(female).append("\n");
        sb.append("- Senior Citizens: ").append(seniors).append("\n");
        sb.append("- PWDs: ").append(pwd).append("\n");
        sb.append("- Solo Parents: ").append(soloParents).append("\n");
        sb.append("- Students: ").append(students).append("\n");
        sb.append("- Unemployed: ").append(unemployed).append("\n");
        sb.append("- 4Ps Beneficiaries: ").append(fourPs).append("\n");
        sb.append("- Residents with Medical History: ").append(withMedicalHistory).append("\n");
        
        return sb.toString();
        
    } catch (Exception e) {
        System.err.println("ERROR in getDemographicSummary: " + e.getMessage());
        e.printStackTrace();
        return "Census data is currently being processed. General community programs are recommended.";
    }
}

        public long getTotalCount() {
            return censusRepo.count();
        }
    /**
     * Returns full demographics as a Map
     */
        public Map<String, Object> getCommunityDemographics() {
            List<CensusRecord> all = censusRepo.findAll();
            Map<String, Object> stats = new LinkedHashMap<>();
            
            long totalResidents = all.size();
            stats.put("totalResidents", totalResidents);
            stats.put("hasData", totalResidents > 0);
            
            if (totalResidents == 0) {
                stats.put("male", 0);
                stats.put("female", 0);
                stats.put("seniors", 0);
                stats.put("pwd", 0);
                stats.put("soloParents", 0);
                stats.put("students", 0);
                stats.put("unemployed", 0);
                stats.put("fourPs", 0);
                stats.put("withMedicalHistory", 0);
                return stats;
            }
            
            stats.put("male", all.stream().filter(r -> r != null && "Male".equalsIgnoreCase(r.getGender())).count());
            stats.put("female", all.stream().filter(r -> r != null && "Female".equalsIgnoreCase(r.getGender())).count());
            stats.put("seniors", all.stream().filter(r -> r != null && Boolean.TRUE.equals(r.isSeniorCitizen())).count());
            stats.put("pwd", all.stream().filter(r -> r != null && Boolean.TRUE.equals(r.isPwd())).count());
            stats.put("soloParents", all.stream().filter(r -> r != null && Boolean.TRUE.equals(r.isSoloParent())).count());
            stats.put("students", all.stream().filter(r -> r != null && r.getOccupation() != null && r.getOccupation().toLowerCase().contains("student")).count());
            stats.put("unemployed", all.stream().filter(r -> r != null && "Unemployed".equalsIgnoreCase(r.getEmploymentStatus())).count());
            stats.put("fourPs", all.stream().filter(r -> r != null && Boolean.TRUE.equals(r.is4psBeneficiary())).count());
            stats.put("withMedicalHistory", all.stream().filter(r -> r != null && r.getMedicalHistory() != null && !r.getMedicalHistory().isEmpty()).count());
            
            return stats;
        }

        /**
         * Returns detailed demographic breakdown with mutually exclusive categories
         * and overlay attributes (PWD breakdown, senior gender, etc.)
         */
        public Map<String, Object> getDetailedDemographics() {
            Map<String, Object> stats = new LinkedHashMap<>();

            // Fetch only the 5 columns needed for demographics (instead of all 50+ entity columns)
            List<Object[]> rows = censusRepo.findActiveDemographicsFields();

            Set<String> uniqueHouseholds = new HashSet<>();

            long childrenCount = 0;        // Age 0-17
            long adultMalesCount = 0;      // Age 18-59, Male
            long adultFemalesCount = 0;    // Age 18-59, Female
            long seniorsCount = 0;         // Age 60+, regardless of gender

            long pwdChildren = 0;
            long pwdAdultMales = 0;
            long pwdAdultFemales = 0;
            long pwdSeniors = 0;

            long seniorMaleCount = 0;
            long seniorFemaleCount = 0;
            long totalPWDs = 0;

            java.time.LocalDate today = java.time.LocalDate.now();

            for (Object[] row : rows) {
                String hhId = (String) row[0];
                if (hhId != null && !hhId.isBlank()) {
                    uniqueHouseholds.add(hhId);
                }
                LocalDate birthDate = (LocalDate) row[1];
                if (birthDate == null) continue;

                int age = java.time.Period.between(birthDate, today).getYears();
                String gender = (String) row[2];
                boolean isPWD = Boolean.TRUE.equals(row[3]);
                boolean isSenior = Boolean.TRUE.equals(row[4]);

                if (age < 18) {
                    childrenCount++;
                } else if (isSenior || age >= 60) {
                    seniorsCount++;
                    if ("Male".equalsIgnoreCase(gender)) {
                        seniorMaleCount++;
                    } else if ("Female".equalsIgnoreCase(gender)) {
                        seniorFemaleCount++;
                    }
                } else {
                    if ("Male".equalsIgnoreCase(gender)) {
                        adultMalesCount++;
                    } else if ("Female".equalsIgnoreCase(gender)) {
                        adultFemalesCount++;
                    }
                }

                if (isPWD) {
                    totalPWDs++;
                    if (age < 18) {
                        pwdChildren++;
                    } else if (isSenior || age >= 60) {
                        pwdSeniors++;
                    } else {
                        if ("Male".equalsIgnoreCase(gender)) {
                            pwdAdultMales++;
                        } else if ("Female".equalsIgnoreCase(gender)) {
                            pwdAdultFemales++;
                        }
                    }
                }
            }

            long householdCount = uniqueHouseholds.size();
            long totalResidents = childrenCount + adultMalesCount + adultFemalesCount + seniorsCount;
            
            stats.put("householdCount", householdCount);
            stats.put("childrenCount", childrenCount);
            stats.put("adultMalesCount", adultMalesCount);
            stats.put("adultFemalesCount", adultFemalesCount);
            stats.put("seniorsCount", seniorsCount);
            stats.put("totalResidents", totalResidents);
            stats.put("pwdCount", totalPWDs);
            stats.put("pwdChildren", pwdChildren);
            stats.put("pwdAdultMales", pwdAdultMales);
            stats.put("pwdAdultFemales", pwdAdultFemales);
            stats.put("pwdSeniors", pwdSeniors);
            stats.put("seniorMaleCount", seniorMaleCount);
            stats.put("seniorFemaleCount", seniorFemaleCount);
            
            return stats;
        }
}