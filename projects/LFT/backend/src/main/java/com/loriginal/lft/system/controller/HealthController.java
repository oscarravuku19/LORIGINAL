package com.loriginal.lft.system.controller;

import com.loriginal.lft.common.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/system")
public class HealthController {

    @GetMapping("/health")
    public ApiResponse<Map<String, String>> health() {
        return ApiResponse.success(
                "LFT backend is operational.",
                Map.of(
                        "application", "LORiginal Forex Trader",
                        "status", "UP"
                )
        );
    }
}
