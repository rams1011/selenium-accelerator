@login
Feature: Login
  Users sign in with a username and password and land in the secure area.

  @smoke
  Scenario: Valid user logs in and out
    Given I am on the "Login" page
    When I fill in the following:
      | Username | ${config:app.user}     |
      | Password | ${config:app.password} |
    And I click "Login button"
    Then I should be on the "Secure Area" page
    And "Heading" should have the text "Secure Area"
    And "Message" should contain the text "You logged into a secure area!"
    When I click "Logout button"
    Then I should be on the "Login" page
    And "Message" should contain the text "You logged out of the secure area!"

  @regression
  Scenario Outline: Invalid login shows "<error>"
    Given I am on the "Login" page
    When I enter "<username>" into "Username"
    And I enter the secret "<password>" into "Password"
    And I press "Enter" in "Password"
    Then "Message" should contain the text "<error>"
    And the url should contain "/login"

    Examples:
      | username  | password             | error                     |
      | wronguser | SuperSecretPassword! | Your username is invalid! |
      | tomsmith  | wrongpassword        | Your password is invalid! |

  Scenario Outline: Invalid login from the data file: <case>
    # The values live in testdata/logins.csv; Examples only list which rows to run.
    Given I use the test data "<case>" from "testdata/logins.csv"
    And I am on the "Login" page
    When I enter "${username}" into "Username"
    And I enter the secret "${password}" into "Password"
    And I press "Enter" in "Password"
    Then "Message" should contain the text "${expectedError}"

    Examples:
      | case           |
      | wrong-user     |
      | wrong-password |

  @regression
  Scenario: Project-specific step built on top of the generic library
    Given I am logged in as the default user
    Then "Logout button" should be visible
