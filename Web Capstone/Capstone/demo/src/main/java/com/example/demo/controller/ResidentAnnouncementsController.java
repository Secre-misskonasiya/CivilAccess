package com.example.demo.controller;

import com.example.demo.model.Announcements;
import com.example.demo.repository.AnnouncementsRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/resident/announcements")
public class ResidentAnnouncementsController {

    @Autowired
    private AnnouncementsRepository announcementsRepository;

    private List<Announcements> loadActiveAnnouncementsLightweight() {
        List<Object[]> rows = announcementsRepository.findActiveForResidentFeed();
        List<Announcements> list = new java.util.ArrayList<>(rows.size());
        for (Object[] r : rows) {
            Announcements a = new Announcements();
            Long id = (Long) r[0];
            a.setId(id);
            a.setTitle((String) r[1]);
            a.setContent((String) r[2]);
            a.setCreatedBy((Long) r[3]);
            a.setPriority((String) r[4]);
            a.setStatus((String) r[5]);
            a.setDatePosted((java.time.LocalDateTime) r[6]);
            String imgToken = (String) r[7];
            if ("MEDIA".equals(imgToken) && id != null) {
                a.setImage("/media/announcement/" + id);
            } else {
                a.setImage(imgToken);
            }
            list.add(a);
        }
        return list;
    }

    /**
     * Main page — shows ALL announcements EXCEPT archived ones.
     * HIGH priority items sorted to top, then newest first within each group.
     * Base64 images are served via cached /media/announcement/{id} URLs instead of inline data URIs.
     */
    @GetMapping
    public String residentAnnouncements(Model model) {
        model.addAttribute("announcements", loadActiveAnnouncementsLightweight());
        return "ResidentAnnouncement";
    }

    /**
     * JSON polling endpoint — same logic as above.
     */
    @GetMapping("/api/feed")
    @ResponseBody
    public List<Announcements> feedApi() {
        return loadActiveAnnouncementsLightweight();
    }

    /**
     * Single announcement JSON — used by the "View full" modal.
     */
    @GetMapping("/{id}")
    @ResponseBody
    public Announcements getOne(@PathVariable Long id) {
        return announcementsRepository.findById(id).orElse(null);
    }

    /**
     * DEBUG endpoint - check what's actually in your database
     * Visit: /resident/announcements/debug
     */
    @GetMapping("/debug")
    @ResponseBody
    public String debug() {
        List<Announcements> all = announcementsRepository.findAll();
        StringBuilder sb = new StringBuilder();
        sb.append("<h2>All Announcements in Database:</h2>");
        sb.append("<table border='1' cellpadding='8' cellspacing='0'>");
        sb.append("<tr><th>ID</th><th>Title</th><th>Priority</th><th>Status</th><th>Date Posted</th></tr>");
        
        for (Announcements a : all) {
            sb.append("<tr>");
            sb.append("<td>").append(a.getId()).append("</td>");
            sb.append("<td>").append(a.getTitle()).append("</td>");
            sb.append("<td>").append(a.getPriority()).append("</td>");
            sb.append("<td>").append(a.getStatus()).append("</td>");
            sb.append("<td>").append(a.getDatePosted()).append("</td>");
            sb.append("</tr>");
        }
        sb.append("</table>");
        
        sb.append("<h3>Filtered Announcements (what should show):</h3>");
        List<Announcements> filtered = announcementsRepository.findAll()
                .stream()
                .filter(a -> a.getStatus() == null || !a.getStatus().equalsIgnoreCase("ARCHIVED"))
                .collect(Collectors.toList());
        
        sb.append("<ul>");
        for (Announcements a : filtered) {
            sb.append("<li>").append(a.getTitle()).append(" - Priority: ").append(a.getPriority()).append(" - Status: ").append(a.getStatus()).append("</li>");
        }
        sb.append("</ul>");
        
        return sb.toString();
    }
}