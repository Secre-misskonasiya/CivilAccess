package com.example.demo.services;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.example.demo.model.Announcements;
import com.example.demo.repository.AnnouncementsRepository;

import net.coobird.thumbnailator.Thumbnails;

@Service
public class AnnouncementsService {

    @Autowired
    private AnnouncementsRepository repository;

    // Displayed at 272x204 on the dashboard card and larger on the
    // /announcements page — 1280x720 covers both without keeping the
    // full original upload (which can be 4600x3000+ from a phone camera).
    private static final int MAX_WIDTH  = 1280;
    private static final int MAX_HEIGHT = 720;
    private static final float JPEG_QUALITY = 0.8f;

    public List<Announcements> getAllAnnouncements() {
        return repository.findAll();
    }

    /**
     * Lightweight summary list that omits the Base64 image column (loaded on demand via /{id} or /media/announcement/{id}).
     */
    public List<Announcements> getAllAnnouncementSummaries() {
        List<Object[]> rows = repository.findAllSummariesWithoutImage();
        List<Announcements> list = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            Announcements a = new Announcements();
            a.setId((Long) r[0]);
            a.setTitle((String) r[1]);
            a.setContent((String) r[2]);
            a.setCreatedBy((Long) r[3]);
            a.setPriority((String) r[4]);
            a.setStatus((String) r[5]);
            a.setDatePosted((LocalDateTime) r[6]);
            list.add(a);
        }
        return list;
    }

    public Announcements getAnnouncementById(Long id) {
        return repository.findById(id).orElse(null);
    }

    public Announcements saveAnnouncement(Announcements announcement) {
        return repository.save(announcement);
    }

    public void deleteAnnouncement(Long id) {
        repository.deleteById(id);
    }

    public Announcements getLatest() {
        List<Announcements> top = repository.findTopActiveOrderByPriorityAndDate(PageRequest.of(0, 1));
        return top.isEmpty() ? null : top.get(0);
    }

    public String getLatestActiveTitle() {
        List<String> top = repository.findLatestActiveTitles(PageRequest.of(0, 1));
        return top.isEmpty() ? null : top.get(0);
    }

    public long countActive() {
        return repository.countByStatusNotIgnoreCase("ARCHIVED");
    }

    public Announcements getById(Long id) {
        return repository.findById(id).orElse(null);
    }

    // =========================================================
    // IMAGE RESIZE — the announcement form sends the image as a
    // base64 data URI inside the JSON body (not a MultipartFile,
    // unlike the avatar upload path). This decodes whatever data
    // URI arrives, shrinks it to MAX_WIDTH x MAX_HEIGHT (preserving
    // aspect ratio, no cropping), and re-encodes it before save.
    //
    // If the image field isn't a data URI (null, or an external
    // URL from some other source) it's passed through unchanged.
    // =========================================================
    public String resizeIfDataUri(String image) throws IOException {
        if (image == null || !image.startsWith("data:image")) {
            return image;
        }

        int commaIdx = image.indexOf(',');
        if (commaIdx < 0) {
            return image; // malformed data URI — leave as-is rather than throw
        }

        String base64 = image.substring(commaIdx + 1);
        byte[] originalBytes = Base64.getDecoder().decode(base64);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thumbnails.of(new ByteArrayInputStream(originalBytes))
                .size(MAX_WIDTH, MAX_HEIGHT)
                .keepAspectRatio(true)
                .outputFormat("jpg")
                .outputQuality(JPEG_QUALITY)
                .toOutputStream(out);

        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }
}