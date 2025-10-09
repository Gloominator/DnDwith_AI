package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.game.CampaignItem;
import com.dndwithai.model.game.CustomItem;
import com.dndwithai.model.game.Item;
import com.dndwithai.model.game.SystemItem;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.ItemService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/db/items")
@RequiredArgsConstructor
@Slf4j
public class DbAdminController {

    private final ItemService itemService;
    private final CampaignService campaignService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) Long campaignId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        // Simplified: ignore pagination server-side for now; return all matching (frontend paginates)
        List<Item> items;
        if (q != null && !q.isBlank()) {
            if ("campaign".equalsIgnoreCase(scope) && campaignId != null) {
                Campaign c = campaignService.getCampaignById(campaignId)
                        .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));
                // Use available items as a broad superset, then filter by type
                items = itemService.searchCampaignItemsByName(q, c).stream().map(i -> (Item) i).toList();
            } else if ("system".equalsIgnoreCase(scope)) {
                items = itemService.searchSystemItemsByName(q).stream().map(i -> (Item) i).toList();
            } else {
                // Default: available items in active context not available here; fall back to system search
                items = itemService.searchSystemItemsByName(q).stream().map(i -> (Item) i).toList();
            }
        } else if (type != null && !type.isBlank()) {
            items = itemService.getItemsByType(type);
        } else {
            // Default: system items only for safety (avoid dumping all)
            items = itemService.getAllSystemItems().stream().map(i -> (Item) i).toList();
        }
        var pageObj = new PageImpl<>(items);
        return ResponseEntity.ok(Map.of(
                "items", pageObj.getContent(),
                "total", pageObj.getTotalElements(),
                "page", page,
                "size", size
        ));
    }

    @PostMapping("/system")
    public ResponseEntity<SystemItem> createSystem(@RequestBody SystemItem body) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(itemService.createSystemItem(body));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PostMapping("/campaign")
    public ResponseEntity<CampaignItem> createCampaign(@RequestBody CampaignItem body, @RequestParam Long campaignId) {
        Campaign c = campaignService.getCampaignById(campaignId)
                .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + campaignId));
        body.setCampaign(c);
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(itemService.createCampaignItem(body));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<Item> update(@PathVariable Long id, @RequestBody ItemUpdateRequest req) {
        // Only CustomItem updates are supported via ItemService (system/campaign are immutable by design)
        if (req.custom != null && Boolean.TRUE.equals(req.custom)) {
            CustomItem ci = new CustomItem();
            ci.setName(req.name);
            ci.setType(req.type);
            ci.setDescription(req.description);
            ci.setTemplate(req.template);
            ci.setProperties(req.properties);
            try {
                return ResponseEntity.ok(itemService.updateCustomItem(id, ci));
            } catch (IllegalArgumentException e) {
                return ResponseEntity.notFound().build();
            }
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    @PostMapping("/{id}/duplicate")
    public ResponseEntity<Item> duplicate(@PathVariable Long id, @RequestParam String newSuggestionId) {
        Item source = itemService.findItemById(id).orElse(null);
        if (source == null) return ResponseEntity.notFound().build();

        // Duplicate into SystemItem by default
        SystemItem dup = new SystemItem();
        dup.setItemIdSuggestion(newSuggestionId);
        dup.setName(source.getName());
        dup.setType(source.getType());
        dup.setDescription(source.getDescription());
        dup.setTemplate(source.getTemplate());
        dup.setProperties(source.getProperties());
        try {
            return ResponseEntity.status(HttpStatus.CREATED).body(itemService.createSystemItem(dup));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> delete(@PathVariable Long id) {
        try {
            if (!itemService.canDeleteItem(id)) {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("success", false, "message", "Item is referenced by player slots"));
            }
            // Only custom items can be deleted via service. For system/campaign, skip for now.
            Item i = itemService.findItemById(id).orElse(null);
            if (i == null) return ResponseEntity.notFound().build();
            if (i instanceof CustomItem) {
                itemService.deleteCustomItem(id);
                return ResponseEntity.ok(Map.of("success", true));
            } else {
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("success", false, "message", "Only custom items can be deleted in this API"));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    @PostMapping("/bulk")
    public ResponseEntity<Map<String, Object>> bulk(@RequestBody BulkImportRequest req) {
        int created = 0, failed = 0;
        for (Item in : req.items) {
            try {
                if ("system".equalsIgnoreCase(req.scope)) {
                    SystemItem s = new SystemItem();
                    s.setItemIdSuggestion(in.getItemIdSuggestion());
                    s.setName(in.getName());
                    s.setType(in.getType());
                    s.setDescription(in.getDescription());
                    s.setTemplate(in.getTemplate());
                    s.setProperties(in.getProperties());
                    itemService.createSystemItem(s);
                    created++;
                } else if ("campaign".equalsIgnoreCase(req.scope) && req.campaignId != null) {
                    Campaign c = campaignService.getCampaignById(req.campaignId)
                            .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + req.campaignId));
                    CampaignItem ci = new CampaignItem();
                    ci.setCampaign(c);
                    ci.setItemIdSuggestion(in.getItemIdSuggestion());
                    ci.setName(in.getName());
                    ci.setType(in.getType());
                    ci.setDescription(in.getDescription());
                    ci.setTemplate(in.getTemplate());
                    ci.setProperties(in.getProperties());
                    itemService.createCampaignItem(ci);
                    created++;
                } else {
                    failed++;
                }
            } catch (Exception ex) {
                failed++;
            }
        }
        return ResponseEntity.ok(Map.of("created", created, "failed", failed));
    }

    @GetMapping("/export")
    public ResponseEntity<List<Item>> export(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) Long campaignId
    ) {
        // Simplified export using same list logic but without paging
        ResponseEntity<Map<String, Object>> resp = list(null, type, scope, campaignId, 0, Integer.MAX_VALUE);
        Map<String, Object> body = resp.getBody();
        @SuppressWarnings("unchecked")
        List<Item> items = body != null ? (List<Item>) body.getOrDefault("items", java.util.Collections.emptyList()) : java.util.Collections.emptyList();
        return ResponseEntity.ok(items);
    }

    @Data
    public static class ItemUpdateRequest {
        public String name;
        public String type;
        public String description;
        public String template;
        public java.util.Map<String, Object> properties;
        public Boolean custom; // to route via CustomItem update
    }

    @Data
    public static class BulkImportRequest {
        public String scope; // system|campaign
        public Long campaignId;
        public List<Item> items;
        public String upsertMode; // skip|update|duplicate (not fully implemented; default skip on conflict)
    }
}


