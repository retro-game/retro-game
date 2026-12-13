package com.github.retro_game.retro_game.controller.form;

import com.github.retro_game.retro_game.controller.validator.MaxBytes;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public class JoinForm {
  @NotNull
  @Size(min = 3, max = 128)
  @Email
  private String email;

  @NotNull
  @Size(min = 3, max = 16)
  @Pattern(regexp = "^[A-Za-z0-9]+( ?[A-Za-z0-9])*$")
  private String name;

  // Bcrypt hashes at most 72 bytes, and the password encoder refuses anything longer.
  @NotNull
  @Size(min = 8, max = 72)
  @MaxBytes(72)
  private String password;

  public String getEmail() {
    return email;
  }

  public void setEmail(String email) {
    this.email = email;
  }

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public String getPassword() {
    return password;
  }

  public void setPassword(String password) {
    this.password = password;
  }
}
