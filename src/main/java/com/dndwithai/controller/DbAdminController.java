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
        try {
            if ("SYSTEM".equalsIgnoreCase(req.itemType)) {
                SystemItem si = new SystemItem();
                si.setName(req.name);
                si.setType(req.type);
                si.setDescription(req.description);
                si.setTemplate(req.template);
                si.setProperties(req.properties);
                return ResponseEntity.ok(itemService.updateSystemItem(id, si));
            } else if ("CAMPAIGN".equalsIgnoreCase(req.itemType)) {
                CampaignItem ci = new CampaignItem();
                ci.setName(req.name);
                ci.setType(req.type);
                ci.setDescription(req.description);
                ci.setTemplate(req.template);
                ci.setProperties(req.properties);
                return ResponseEntity.ok(itemService.updateCampaignItem(id, ci));
            } else {
                CustomItem cu = new CustomItem();
                cu.setName(req.name);
                cu.setType(req.type);
                cu.setDescription(req.description);
                cu.setTemplate(req.template);
                cu.setProperties(req.properties);
                return ResponseEntity.ok(itemService.updateCustomItem(id, cu));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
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
            itemService.deleteItemAny(id);
            return ResponseEntity.ok(Map.of("success", true));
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
        if (req == null || req.items == null) {
            return ResponseEntity.badRequest().body(Map.of("created", 0, "failed", 0));
        }
        boolean toSystem = "system".equalsIgnoreCase(req.scope) || req.scope == null;
        Campaign campaign = null;
        if ("campaign".equalsIgnoreCase(req.scope)) {
            if (req.campaignId == null) return ResponseEntity.badRequest().body(Map.of("error", "campaignId required for campaign scope"));
            campaign = campaignService.getCampaignById(req.campaignId)
                    .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + req.campaignId));
        }

        for (Map<String, Object> m : req.items) {
            try {
                if (m == null) { failed++; continue; }
                String suggestion = str(m, "itemIdSuggestion");
                if (suggestion == null) suggestion = str(m, "item_id_suggestion");
                String name = str(m, "name");
                String type = str(m, "type");
                String description = str(m, "description");
                String template = str(m, "template");
                @SuppressWarnings("unchecked")
                Map<String, Object> properties = (Map<String, Object>) m.get("properties");
                if (properties == null) {
                    // Some spell rows may provide effects/level/castType at root
                    properties = new java.util.HashMap<>();
                    Object effects = m.get("effects");
                    if (effects instanceof java.util.List<?>) properties.put("effects", (java.util.List<?>) effects);
                    Object level = m.get("level"); if (level instanceof Number) properties.put("level", level);
                    Object isPassive = m.get("isPassive"); if (isPassive instanceof Boolean) properties.put("isPassive", isPassive);
                    Object castType = m.get("castType"); if (castType instanceof String) properties.put("castType", castType);
                }

                if (toSystem) {
                    SystemItem s = new SystemItem();
                    s.setItemIdSuggestion(suggestion != null ? suggestion : safeSuggest(name));
                    s.setName(name);
                    s.setType(type);
                    s.setDescription(description);
                    s.setTemplate(template);
                    s.setProperties(properties != null ? properties : new java.util.HashMap<>());
                    itemService.createSystemItem(s);
                    created++;
                } else {
                    CampaignItem ci = new CampaignItem();
                    ci.setCampaign(campaign);
                    ci.setItemIdSuggestion(suggestion != null ? suggestion : safeSuggest(name));
                    ci.setName(name);
                    ci.setType(type);
                    ci.setDescription(description);
                    ci.setTemplate(template);
                    ci.setProperties(properties != null ? properties : new java.util.HashMap<>());
                    itemService.createCampaignItem(ci);
                    created++;
                }
            } catch (Exception ex) {
                failed++;
            }
        }
        return ResponseEntity.ok(Map.of("created", created, "failed", failed));
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof String ? (String) v : null;
    }

    private static String safeSuggest(String name) {
        if (name == null) return "item_" + System.currentTimeMillis();
        return name.toLowerCase().replaceAll("[^a-z0-9_-]", "_");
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
        public String type; // WEAPON|ARMOR|SPELL|ABILITY|...
        public String description;
        public String template;
        public java.util.Map<String, Object> properties;
        public String itemType; // SYSTEM|CAMPAIGN|CUSTOM
    }

    @Data
    public static class BulkImportRequest {
        public String scope; // system|campaign
        public Long campaignId;
        public List<Map<String, Object>> items; // accept loose DTOs to avoid Item polymorphic issues
        public String upsertMode; // skip|update|duplicate (not implemented)
    }
}


