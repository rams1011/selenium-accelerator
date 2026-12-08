# Signed-in tests without hand-written sign-in code

Status: implemented (not committed). Added while testing: `auth.timeout` (60 s) for a server waking up, and
`auth.*` settings are no longer treated as secrets by the masker.

## Context

A generated project needs a hand-written base class before its tests can reach pages behind the sign-in
(tx-traveldesk-automation's `SignedInTest`). Writing it surfaced a framework bug: `auth.signed.in` named
`Trips > Sign out button`, whose second locator `css=button.btn` also matched the **Sign in** button. A failed
sign-in passed as a success, and every later test failed on a page that showed the sign-in form.

This plan covers three changes:

1. `SignedInTest` in the framework.
2. A signed-in check that can't be fooled by the sign-in page.
3. Generated tests that extend `SignedInTest`.

It does not cover the watch writing `auth.*` settings itself. That is workstream F of
`generator-hand-edits-automation.md`, which stays as planned. Both plans use the same default user alias (`user`)
and the same marker check, so F's output works with this plan unchanged.

## 1. `SignedInTest` in accelerator-core

New class `accelerator-core/src/main/java/com/accelerator/base/SignedInTest.java`:

```java
public abstract class SignedInTest extends BaseTest {
    @BeforeMethod(alwaysRun = true)
    public void signIn() { ... }          // runs after BaseTest.setUpBrowser (superclass first)

    /** The test user; override for a role, e.g. return "approver". */
    protected String user() { return ConfigManager.get("auth.default.user", "user"); }
}
```

`signIn()` does this:
- If `users.<alias>.username` is missing:
  - log one line naming the exact variables, using `ConfigManager.envName` (`UI_USERS_ADMIN_USERNAME`, …);
  - then **skip** the test or **fail** it, depending on `auth.missing.user`:
    - `skip` (the default) suits local runs without credentials;
    - `fail` suits CI, where a missing secret must not turn the run green with everything skipped.
- Otherwise it calls `Auth.signInAs(user())`. If that fails, it logs `Sign-in as '<alias>' failed: <reason>` and
  rethrows, so the reason is in the log and not only in the IDE's configuration-failure view.

New settings in `accelerator-defaults.properties`:

| Setting | Default | Meaning |
|---|---|---|
| `auth.default.user` | `user` | alias `SignedInTest` signs in as (matches plan F's `users.user.username`) |
| `auth.missing.user` | `skip` | `skip` or `fail` when the test user isn't configured |

The README's "sign in" part and the archetype's README mention `SignedInTest`. The archetype's sample `HomeTest`
stays a public-page test.

## 2. A signed-in check the sign-in page can't fool (`FormSignIn`)

Two guards. Each would have caught the TravelDesk failure on its own.

**a. The marker must not match the sign-in form.** In `FormSignIn.signIn`, while the form is on screen (after typing
the user name, before submit), check every locator of `auth.signed.in` **without waiting**. If any one is visible,
stop with:

> auth.signed.in 'Trips > Sign out button' is visible on the sign-in page (locator css=button.btn), so it can't tell
> signed in from signed out. Name an element only shown when signed in, or remove that locator from the page file.

The check runs once per marker per run (cached), so it costs one `findElements` per locator. `url:` markers aren't
checked, because the address is the same before and after sign-in for apps like TravelDesk; part b covers them.

**b. Signed in also means the form is gone.** `waitUntilSignedIn` and `isSignedIn` (the latter used when a saved
session is restored) require the marker **and** that the `auth.password` field is no longer shown. That catches a
rejected password even with a marker check that passes, and a restored session that the app ignored.
- The password-field check must not wait: absent is the expected case, and waiting would add the explicit timeout
  to every sign-in.
- Sign-in pages that keep the password field after signing in (rare) can turn this off with
  `auth.signed.in.form.gone=false`.

A new no-wait helper is needed for both:
- `SmartElement.isDisplayedNow()`: true if any locator finds a visible element now, with no implicit or explicit
  wait, and no fallback or fingerprint healing.
- It goes next to `isDisplayed(int)`, which keeps today's behaviour.

## 3. Generated tests extend `SignedInTest` (`CodeGenerator.testClass`)

When `--code --test` writes a test class:

| Page | Base class |
|---|---|
| The sign-in page: the page named by `auth.page`, or else the page file with a password field | `BaseTest` |
| Every other page, when the project has a sign-in page | `com.accelerator.base.SignedInTest` |
| Every page, when there is no sign-in page (no `auth.page` file and no password field anywhere) | `BaseTest` |

`auth.page` has a default (`Login`), so "the project has a sign-in page" means a page file by that name exists, or
some page file has a password field. That way an app with no sign-in gets no `SignedInTest` and no skipped tests.

The class comment changes from "Sign in first if the page needs it." to either:
- "Signs in as the test user first (SignedInTest)", or
- "The sign-in page: open without signing in".

The sign-in page's test class also gets `validCredentialsSignIn()`, written like the one in tx-traveldesk-automation:
- reads the alias from `auth.default.user` and the user from `Credentials.of(alias)`;
- fills the form with the generated `enter…` methods of the fields named by `auth.username` / `auth.password`;
- clicks `auth.submit`;
- checks the marker from `auth.signed.in`.

If any of those names isn't an element of the page file, the test isn't generated. The class gets a comment saying
which name is missing.

Existing test classes are written once and kept, as today. The generator doesn't touch them, so projects move over
by hand: see Migration.

## Migration (tx-traveldesk-automation)

- Delete `src/test/java/com/tx/traveldesk/ui/tests/SignedInTest.java`. In the ten test classes, import
  `com.accelerator.base.SignedInTest` in its place (a find-and-replace of the import; the class name stays the same).
- `default.properties`: add `auth.default.user=admin`.
- `LoginTest.validCredentialsSignIn`: use `ConfigManager.get("auth.default.user")` in place of `SignedInTest.USER`.
- `auth.signed.in=Trips > My trips link` stays. With 2b, the earlier `Sign out button` marker would also have failed
  correctly.
- Needs the accelerator rebuilt and installed (`mvn install`) first.

## Tests (accelerator-tests, against LocalSite)

- `SignedInTest`:
  - no user configured: skipped, with the log line;
  - `auth.missing.user=fail`: fails;
  - user configured: signed in, and the second test reuses the session;
  - `user()` overridden: signs in as that alias.
- `FormSignIn`:
  - a marker whose second locator matches the sign-in button fails with the new message. This needs a decoy page
    file on the local site's sign-in page, like TravelDesk's `button.btn`;
  - a wrong password with a valid marker fails at sign-in (2b), not on the next page;
  - a restored session the app rejects leads to signing in again.
- `CodeGeneratorTest`:
  - the login page extends `BaseTest` and has `validCredentialsSignIn`;
  - other pages extend `SignedInTest`;
  - a project without a sign-in page uses `BaseTest` everywhere;
  - a missing `auth.username` element gives the comment and no test.
- The full suite, SpotBugs, and the reference capture before and after (the generated page files must not change;
  only the test classes do).

## Docs

- User guide, sign-in section:
  - `SignedInTest`, `auth.default.user` and `auth.missing.user`;
  - choosing `auth.signed.in` (an element never present on the sign-in page), and the new error message.
- CHANGELOG: under "Added" (`SignedInTest`, the settings, `isDisplayedNow`) and "Fixed" (a sign-in that failed could
  pass when a marker locator matched the sign-in page).

## Not in this plan

- The watch writing `auth.*` and choosing the marker: plan F. When F is built, its marker choice uses 2a's check.
- Per-class users by annotation (`@SignInAs("approver")`): overriding `user()` covers it for now.
- Typed `open()` in generated page objects, so `new X().open().enterY(…)` chains. It's a separate generator fix; the
  generated "Next:" comment shows that chain today and doesn't compile.

## Critical files

- `accelerator-core/src/main/java/com/accelerator/base/SignedInTest.java` (new)
- `accelerator-core/src/main/java/com/accelerator/auth/FormSignIn.java`
- `accelerator-core/src/main/java/com/accelerator/core/SmartElement.java` (`isDisplayedNow`)
- `accelerator-core/src/main/resources/config/accelerator-defaults.properties`
- `accelerator-discovery/src/main/java/com/accelerator/generator/CodeGenerator.java` (`testClass`, a new `isSignInPage`)
- `accelerator-tests/src/test/java/...` (the tests above), `docs/user-guide.html`, `CHANGELOG.md`

## Verification

1. `mvn install` from the root: the suite passes, SpotBugs reports 0, and `git status` is clean apart from the intended
   changes.
2. In tx-traveldesk-automation, after the migration, run these from IntelliJ and Maven:
   - without the variables: tests skipped, with the log line;
   - with a wrong password: `Sign-in as 'admin' failed`, and no page-level failures afterwards;
   - with the right credentials: the signed-in tests run.
3. `--code --test` into a scratch folder from the TravelDesk page files: `LoginTest` extends `BaseTest` with
   `validCredentialsSignIn`, and the others extend `SignedInTest`.
