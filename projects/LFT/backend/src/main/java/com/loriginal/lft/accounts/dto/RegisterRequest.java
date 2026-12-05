
package com.loriginal.lft.accounts.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(

        @NotBlank(message = "Email is required.")
        @Email(message = "Enter a valid email address.")
        @Size(max = 255, message = "Email is too long.")
        String email,

        @NotBlank(message = "Password is required.")
        @Size(min = 12, max = 72,
                message = "Password must contain between 12 and 72 characters.")
        String password,

        @NotBlank(message = "First name is required.")
        @Size(max = 100, message = "First name is too long.")
        String firstName,

        @NotBlank(message = "Last name is required.")
        @Size(max = 100, message = "Last name is too long.")
        String lastName

) {
}
