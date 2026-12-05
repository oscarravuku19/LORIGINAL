
package com.loriginal.lft.accounts.controller;

import com.loriginal.lft.accounts.dto.RegisterRequest;
import com.loriginal.lft.accounts.dto.RegisterResponse;
import com.loriginal.lft.accounts.entity.SystemUser;
import com.loriginal.lft.accounts.service.SystemUserService;
import com.loriginal.lft.common.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final SystemUserService userService;

    public AccountController(SystemUserService userService) {
        this.userService = userService;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<RegisterResponse>> register(
            @Valid @RequestBody RegisterRequest request
    ) {
        SystemUser user = userService.registerUser(
                request.email(),
                request.password(),
                request.firstName(),
                request.lastName()
        );

        RegisterResponse response = new RegisterResponse(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.getCreatedAt()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success(
                        "Account registered successfully.",
                        response
                ));
    }
}
