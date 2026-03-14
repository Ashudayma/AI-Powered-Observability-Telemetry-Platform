package com.observability.api.controller;

import com.observability.api.service.ServiceQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/services")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class ServicesController {

    private final ServiceQueryService serviceService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> listAll() {
        var services = serviceService.getAllServices();
        return ResponseEntity.ok(Map.of("services", services, "count", services.size()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getById(@PathVariable String id) {
        return serviceService.getById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> stats() {
        return ResponseEntity.ok(serviceService.getPlatformStats());
    }
}
