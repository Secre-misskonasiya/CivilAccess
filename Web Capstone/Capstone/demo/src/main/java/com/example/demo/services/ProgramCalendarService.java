package com.example.demo.services;

import com.example.demo.model.ProgramCalendar;
import com.example.demo.repository.ProgramCalendarRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.util.List;

@Service
public class ProgramCalendarService {

    private final ProgramCalendarRepository repository;
    private final ObjectMapper objectMapper; 

    public ProgramCalendarService(ProgramCalendarRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public ProgramCalendar createEventFromRecommendation(String jsonPart, Long programId) throws Exception {
        ProgramCalendar event = objectMapper.readValue(jsonPart, ProgramCalendar.class);

        if (event.getEventDate() == null || event.getStartTime() == null || event.getLocation() == null) {
            throw new IllegalArgumentException("Incomplete event details found in the AI response.");
        }

        event.setProgramId(programId);
        return repository.save(event);
    }
    
    public List<ProgramCalendar> getAllEvents() {
        return repository.findAll();
    }

    public List<ProgramCalendar> getEventsBetween(LocalDate start, LocalDate end) {
        return repository.findByEventDateBetweenOrderByEventDateAscStartTimeAsc(start, end);
    }

    public long countEventsFrom(LocalDate fromDate) {
        return repository.countByEventDateGreaterThanEqual(fromDate);
    }

    public long countEventsBetween(LocalDate start, LocalDate end) {
        return repository.countByEventDateBetween(start, end);
    }

    public long[] getPollSummary() {
        List<Object[]> rows = repository.getPollSummary();
        if (rows == null || rows.isEmpty()) return new long[]{0L, 0L};
        Object[] r = rows.get(0);
        long count = r[0] != null ? ((Number) r[0]).longValue() : 0L;
        long maxId = r[1] != null ? ((Number) r[1]).longValue() : 0L;
        return new long[]{count, maxId};
    }

    public List<ProgramCalendar> getEventsByProgram(Long programId) {
        return repository.findByProgramId(programId);
    }

    public ProgramCalendar saveEvent(ProgramCalendar event) {
        
        if (event.getProgramBudget() == null) {
            event.setProgramBudget(0);
        }
        return repository.save(event);
    }

    public void deleteEvent(Long id) {
        repository.deleteById(id);
    }
}