package gg.valkyria.discord;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
class LinkCodesTest {
 @Test void singleUse(){var c=new LinkCodes();var p=UUID.randomUUID();String k=c.issue(p,0,100);assertEquals(p,c.consume(k,1));assertNull(c.consume(k,2));}
 @Test void expires(){var c=new LinkCodes();String k=c.issue(UUID.randomUUID(),0,10);assertNull(c.consume(k,10));}
 @Test void replacement(){var c=new LinkCodes();var p=UUID.randomUUID();String a=c.issue(p,0,100);String b=c.issue(p,1,100);if(!a.equals(b))assertNull(c.consume(a,2));assertEquals(p,c.consume(b,2));}
}
