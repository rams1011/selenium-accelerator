package com.accelerator.bdd.steps;

import com.accelerator.messages.MailQuery;
import com.accelerator.messages.Mailbox;
import com.accelerator.messages.Message;
import com.accelerator.messages.SmsInbox;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.When;

/**
 * Codes and links sent by email or SMS (see {@link Mailbox} and {@link SmsInbox} for the settings).
 * <pre>
 *   Given I use a new email address as "email"
 *   When I enter "${email}" into "Email"
 *   And I click "Sign up button"
 *   And I wait for an email to "${email}" with the subject "Confirm your account"
 *   And I open the link in the email containing "/confirm"
 *
 *   When I wait for an email to "${email}" with the subject "Your sign-in code"
 *   And I store the code from the email as "code"
 *   And I enter the secret "${code}" into "One-time code"
 * </pre>
 */
public class MessageSteps extends StepSupport {

    private Message email;
    private Message sms;

    @Given("I use a new email address as {string}")
    public void newAddress(String variable) {
        ctx().put(v(variable), Mailbox.uniqueAddress());
    }

    @When("I wait for an email to {string} with the subject {string}")
    public void waitForEmail(String to, String subject) {
        email = Mailbox.get().waitFor(MailQuery.to(v(to)).subject(v(subject)));
    }

    @When("I wait for an email to {string} containing {string}")
    public void waitForEmailContaining(String to, String text) {
        email = Mailbox.get().waitFor(MailQuery.to(v(to)).containing(v(text)));
    }

    /** The first 6-digit number, or message.code.pattern. Masked in reports. */
    @When("I store the code from the email as {string}")
    public void emailCode(String variable) {
        ctx().put(v(variable), email().code());
    }

    @When("I open the link in the email containing {string}")
    public void openLink(String containing) {
        driver().get(email().link(v(containing)));
        com.accelerator.element.Waits.pageReady();
    }

    @When("I store the link in the email containing {string} as {string}")
    public void storeLink(String containing, String variable) {
        ctx().put(v(variable), email().link(v(containing)));
    }

    @When("I store the code from the SMS to {string} as {string}")
    public void smsCode(String number, String variable) {
        sms = SmsInbox.waitFor(v(number), null);
        ctx().put(v(variable), sms.code());
    }

    private Message email() {
        if (email == null) {
            throw new IllegalStateException("No email yet: start with 'I wait for an email to \"...\" with the subject \"...\"'");
        }
        return email;
    }
}
