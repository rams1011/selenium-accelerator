Feature: Production steps on the local test site
  Runs in the framework checks (testng-framework.xml) against com.example.local.LocalSite.

  Scenario: Two users at once, tabs and the API
    Given I sign in as user "local"
    And I am working on the "Local Home" page
    Then "Signed in as" should have the text "Signed in as ada"

    When I switch to the browser "visitor"
    Then "Signed in as" should have the text "Not signed in"
    When I switch to the browser "main"
    Then "Signed in as" should have the text "Signed in as ada"

    When I open a new tab with the url "/shadow.html"
    And I click "Shadow sign out button"
    Then "Shadow result" should have the text "signed out from the shadow DOM"
    When I switch to the tab with "Home"
    Then "Signed in as" should have the text "Signed in as ada"

    When I call the API "GET" "/api/items"
    Then the API response status should be 200
    When I store "0.name" from the API response as "firstItem"
    And I open the url "/items.html"
    Then the page should contain "${firstItem}"
    And I delete "/api/items/${run.id}" through the API after the scenario
