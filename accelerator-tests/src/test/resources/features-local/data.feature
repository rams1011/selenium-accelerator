Feature: Test data from page file rules
  pages/local-signup.yaml says what each field accepts; testdata/local-signup.csv was made from it by 'accelerator data'.

  Scenario: Valid data made from the rules
    Given I am on the "Local Signup" page
    When I fill in the form with valid data
    And I click "Sign up button"
    Then "Result" should contain the text "Signed up ${Username}"

  Scenario: The fields enforce their rules
    Given I am on the "Local Signup" page
    Then "Username" should enforce its rules
    And "Age" should enforce its rules
    And "Country" should enforce its rules

  Scenario Outline: A generated row that breaks a rule is not sent: <row>
    Given I am on the "Local Signup" page
    When I fill in the form with the test data "<row>" from "testdata/local-signup.csv"
    And I click "Sign up button"
    Then "Result" should be empty

    Examples:
      | row                |
      | Zip wrong format   |
      | contact_email empty |
      | Terms not ticked   |
