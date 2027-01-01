package com.gvw.gvwbackend.controller;

import com.gvw.gvwbackend.dto.request.ChangePasswordRequestDTO;
import com.gvw.gvwbackend.dto.request.LoginRequestDTO;
import com.gvw.gvwbackend.dto.request.TriggerPasswordResetRequestDTO;
import com.gvw.gvwbackend.dto.response.LoginResponseDTO;
import com.gvw.gvwbackend.exception.ErrorAction;
import com.gvw.gvwbackend.exception.ErrorDomain;
import com.gvw.gvwbackend.exception.ErrorResource;
import com.gvw.gvwbackend.exception.handler.ErrorContext;
import com.gvw.gvwbackend.service.AuthService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
public class AuthController {
  private final AuthService authService;

  public AuthController(AuthService authService) {
    this.authService = authService;
  }

  @PostMapping("/login")
  @ErrorContext(domain = ErrorDomain.AUTH, action = ErrorAction.AUTH, resource = ErrorResource.NONE)
  public LoginResponseDTO login(@Valid @RequestBody LoginRequestDTO loginRequest) {
    return authService.login(loginRequest);
  }

  @GetMapping("/auto")
  @ErrorContext(domain = ErrorDomain.AUTH, action = ErrorAction.AUTH, resource = ErrorResource.NONE)
  public Map<String, String> autoLogin(@RequestAttribute("userId") String userId) {
    String email = authService.autoLogin(userId);
    return Map.of("email", email);
  }

  @GetMapping("/logout")
  @ResponseStatus(HttpStatus.OK)
  public void logout(@RequestAttribute("userId") String userId) {
    authService.logout(userId);
  }

  @PostMapping("/trigger/reset")
  @ResponseStatus(HttpStatus.OK)
  public void triggerPasswordReset(@Valid @RequestBody TriggerPasswordResetRequestDTO request) {
    authService.triggerPasswordReset(request);
  }

  @PostMapping("/change-password")
  @ResponseStatus(HttpStatus.OK)
  public void changePassword(@Valid @RequestBody ChangePasswordRequestDTO request) {
    authService.changePassword(request);
  }
}
