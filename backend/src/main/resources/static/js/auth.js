"use strict";
// The login and register pages. Both log in on success (the server sets the cookie) and go to
// the library.
document.addEventListener("DOMContentLoaded", () => {
  const error = document.getElementById("error");
  const value = id => document.getElementById(id).value;

  async function submit(event, send) {
    event.preventDefault();
    Api.hide(error);
    const button = event.target.querySelector("button[type=submit]");
    button.disabled = true;
    try {
      await send();
      window.location.href = "/";
    } catch (e) {
      Api.show(error, e.message);
      button.disabled = false;
    }
  }

  const login = document.getElementById("login-form");
  if (login) {
    login.addEventListener("submit", e => submit(e, () =>
      Api.post("/api/auth/login", { email: value("email"), password: value("password") })));
  }

  const register = document.getElementById("register-form");
  if (register) {
    register.addEventListener("submit", e => submit(e, async () => {
      if (value("password") !== value("password2")) throw new Error("The two passwords are not the same.");
      return Api.post("/api/auth/register",
        { name: value("name"), email: value("email"), password: value("password") });
    }));
  }
});
