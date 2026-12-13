package com.github.retro_game.retro_game.controller.form;

import com.github.retro_game.retro_game.controller.validator.MaxBytes;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class ResetPasswordForm {

  // Bcrypt hashes at most 72 bytes, and the password encoder refuses anything longer.
  @NotNull
  @Size(min = 8, max = 72)
  @MaxBytes(72)
  private String password;

  public String getPassword() {
    return password;
  }

  public void setPassword(String password) {
    this.password = password;
  }
}
