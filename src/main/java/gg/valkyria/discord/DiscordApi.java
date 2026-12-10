package gg.valkyria.discord;
import java.util.Map;
/** Publish to a configured logical route. Never pass secrets or raw channel IDs. */
public interface DiscordApi {
    void publicChat(java.util.UUID player,String name,String message);
    void publish(String route,String title,Map<String,String> fields);
}
