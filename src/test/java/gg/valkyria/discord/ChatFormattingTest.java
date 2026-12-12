package gg.valkyria.discord;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ChatFormattingTest {
    @Test void preservesOrdinaryLettersAndPunctuation(){
        assertEquals("Control? Purple {Clan} \\ hello!",ValkyriaDiscordPlugin.chatLiteral("Control? Purple {Clan} \\ hello!"));
    }
    @Test void stripsLegacyColorsAndControls(){
        assertEquals("Zeus Marco Champion",ValkyriaDiscordPlugin.chatLiteral("§6Zeus\nMarco\t§dChampion"));
    }
    @Test void escapesDiscordFormatting(){
        assertEquals("\\[Zeus\\] player\\_name \\*hello\\*",ValkyriaDiscordPlugin.discordMarkdown("[Zeus] player_name *hello*"));
    }
}
