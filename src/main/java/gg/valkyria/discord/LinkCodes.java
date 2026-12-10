package gg.valkyria.discord;
import java.security.SecureRandom;
import java.util.*;
final class LinkCodes {
    private final SecureRandom random=new SecureRandom();
    private final Map<String,Code> codes=new HashMap<>();
    record Code(UUID player,long expires){}
    synchronized String issue(UUID player,long now,long ttl){
        codes.entrySet().removeIf(e->e.getValue().expires()<=now||e.getValue().player().equals(player));
        String code;do{code=String.format(Locale.ROOT,"%08d",random.nextInt(100000000));}while(codes.containsKey(code));
        codes.put(code,new Code(player,now+ttl));return code;
    }
    synchronized UUID consume(String code,long now){
        Code c=codes.remove(code);return c==null||c.expires()<=now?null:c.player();
    }
    synchronized void invalidate(UUID id){codes.entrySet().removeIf(e->e.getValue().player().equals(id));}
}
