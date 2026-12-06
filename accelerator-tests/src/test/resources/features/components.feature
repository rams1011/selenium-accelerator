@components @regression
Feature: Common UI components
  Generic steps for tables, dropdowns, checkboxes, dynamic content and alerts.

  Scenario: Read and check a data table
    Given I am on the "Tables" page
    Then the table "Users table" should have 4 rows
    And there should be 4 "Table rows"
    And in the table "Users table" the row with "Last Name" "Smith" should have "Email" "jsmith@gmail.com"
    And the table "Users table" should contain the rows:
      | Last Name | First Name | Due     |
      | Bach      | Frank      | $51.00  |
      | Conway    | Tim        | $50.00  |

  Scenario: Store a value and reuse it later
    Given I am on the "Tables" page
    When I store the text of "xpath=//table[@id='table1']//td[normalize-space()='Doe']/following-sibling::td[1]" as "firstName"
    Then the page should contain "${firstName}"
    And the table "Users table" should contain the rows:
      | Last Name | First Name   |
      | Doe       | ${firstName} |

  Scenario: Native dropdown
    Given I am on the "Dropdown" page
    Then "Dropdown" should have the options:
      | Please select an option |
      | Option 1                |
      | Option 2                |
    When I select "Option 2" from "Dropdown"
    Then "Dropdown" should have "Option 2" selected

  Scenario: Checkboxes
    Given I am on the "Checkboxes" page
    Then "Second checkbox" should be checked
    When I check "First checkbox"
    And I uncheck "Second checkbox"
    Then "First checkbox" should be checked
    And "Second checkbox" should not be checked
    And "Page heading" should have the text "Checkboxes"

  Scenario: Content that loads asynchronously (assertions wait automatically)
    Given I am on the "Dynamic Loading" page
    When I click "Start button"
    Then "Result" should have the text "Hello World!"
    And "Loading indicator" should not be visible

  Scenario: JavaScript alerts and prompts
    Given I am on the "JavaScript Alerts" page
    When I click "JS Alert button"
    Then the alert should say "I am a JS Alert"
    When I accept the alert
    Then "Result" should have the text "You successfully clicked an alert"
    When I click "JS Prompt button"
    And I type "${random.alpha:6}" into the prompt and accept it
    Then "Result" should match the pattern "You entered: [a-z]{6}"
