package a.br;
import org.junit.Test;
import static org.junit.Assert.*;
public class SubscriptionUrlPolicyTest {
 @Test public void acceptsOnlyHttpAndHttps(){assertTrue(SubscriptionUrlPolicy.isValidUrl("https://example.com/filter.txt"));assertTrue(SubscriptionUrlPolicy.isValidUrl("http://example.com/filter.txt"));assertFalse(SubscriptionUrlPolicy.isValidUrl("file:///data/filter.txt"));assertFalse(SubscriptionUrlPolicy.isValidUrl("ftp://example.com/filter.txt"));assertFalse(SubscriptionUrlPolicy.isValidUrl("https:///filter.txt"));assertFalse(SubscriptionUrlPolicy.isValidUrl("https://u:p@example.com/filter.txt"));}
 @Test public void countsRulesNotComments(){assertEquals(2,SubscriptionUrlPolicy.countRules("! title\n[Adblock Plus 2.0]\n||ads.example^\n@@||ok.example^"));}
 @Test public void rejectsHtmlAndEmpty(){assertFalse(SubscriptionUrlPolicy.isValidFilterText("<!doctype html><html><body>404</body></html>"));assertFalse(SubscriptionUrlPolicy.isValidFilterText("  "));assertTrue(SubscriptionUrlPolicy.isValidFilterText("! title\n||ads.example^"));}
 @Test public void idsAreStableCanonicalAndUrlSpecific(){
  assertEquals(SubscriptionUrlPolicy.idForUrl("https://a.example/list.txt"),SubscriptionUrlPolicy.idForUrl("https://a.example/list.txt"));
  assertEquals(SubscriptionUrlPolicy.idForUrl("https://easylist.to/easylist/easylist.txt"),SubscriptionUrlPolicy.idForUrl("https://easylist-downloads.adblockplus.org/easylist.txt"));
  assertEquals(SubscriptionUrlPolicy.idForUrl("https://easylist.to/easylist/easyprivacy.txt"),SubscriptionUrlPolicy.idForUrl("https://easylist-downloads.adblockplus.org/easyprivacy.txt"));
  assertNotEquals(SubscriptionUrlPolicy.idForUrl("https://a.example/list.txt"),SubscriptionUrlPolicy.idForUrl("https://b.example/list.txt"));
 }
}
