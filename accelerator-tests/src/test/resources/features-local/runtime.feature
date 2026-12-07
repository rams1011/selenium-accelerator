Feature: Page files at run time
  Frames, ready: and waitFor: from pages/local-runtime.yaml, and values set by kind.

  Scenario: A form with a payment iframe
    Given I am on the "Local Runtime" page
    When I set "Name" to "Ada"
    And I set "Size" to "Large"
    And I set "Agree" to "true"
    And I set "Colour" to "Red"
    And I set "Card number" to "4111111111111111"
    And I click "Pay now button"
    Then "Paid status" should have the text "paid"
    And "Name" should have the value "Ada"
    And "Size" should have "Large" selected
    And "Agree" should be checked
    And "Colour" should have the text "Red"
    When I click "Save button"
    Then "Saved message" should have the text "Saved"
