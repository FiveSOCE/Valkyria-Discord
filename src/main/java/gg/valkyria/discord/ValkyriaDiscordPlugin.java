package gg.valkyria.discord;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.dv8tion.jda.api.*;
import net.dv8tion.jda.api.entities.*;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ValkyriaDiscordPlugin extends JavaPlugin implements Listener,DiscordApi {
    private volatile JDA jda;
    private LinkStore store;
    private final LinkCodes codes=new LinkCodes();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<String,Long> attempts=new ConcurrentHashMap<>();
    private final AtomicBoolean stopping=new AtomicBoolean();
    private final AtomicBoolean statusBusy=new AtomicBoolean();
    private String guild,server;
    private String lastMaintenance;
    private final Set<String> auditSeen=new LinkedHashSet<>();
    private boolean auditStarted;
    private String leaderboardWeek="";
    private volatile String statusMessage="";
    private volatile String statusText="Starting";
    private volatile boolean readyForStatus;
    private final Map<String,Long> chatTimes=new ConcurrentHashMap<>();
    private final Map<String,String> routes=new HashMap<>();
    private final Map<String,Boolean> flags=new HashMap<>();
    @Override public void onEnable(){
        saveDefaultConfig();getDataFolder().mkdirs();
        guild=getConfig().getString("network.guild-id","");server=getConfig().getString("network.server-id","factions");
        var features=getConfig().getConfigurationSection("features");if(features!=null)for(String k:features.getKeys(false))flags.put(k,features.getBoolean(k));
        for(String route:List.of("punishments","reports","maintenance","server-status","account-links","staff-audit","store-logs","bot-logs","chat","events","leaderboard","seasons","twilight-traveler")){
            boolean local=Set.of("chat","events","leaderboard","seasons","twilight-traveler").contains(route);
            routes.put(route,getConfig().getString((local?"servers."+server+".channels.":"channels.")+route,""));
        }
        statusMessage=getConfig().getString("status.message-id","");
        try{store=new LinkStore(getDataFolder().toPath().resolve("accounts.db"));}catch(Exception ex){getLogger().severe("Account database unavailable: "+ex.getMessage());getServer().getPluginManager().disablePlugin(this);return;}
        Bukkit.getServicesManager().register(DiscordApi.class,this,this,ServicePriority.Normal);
        Bukkit.getPluginManager().registerEvents(this,this);
        bindEvents();
        Bukkit.getScheduler().runTaskTimer(this,this::offlineSync,1200L,Math.max(300,getConfig().getLong("rank-sync.offline-interval-seconds",1800))*20L);
        leaderboardWeek=getConfig().getString("leaderboard.last-week","");
        Bukkit.getScheduler().runTaskTimer(this,this::auditTick,100L,200L);
        Bukkit.getScheduler().runTaskTimer(this,this::leaderboardTick,200L,1200L);
        if(getConfig().getBoolean("network.gateway-enabled",true)){
            String envName=getConfig().getString("network.token-environment","VALKYRIA_DISCORD_TOKEN").strip();
            String envToken=envName.isEmpty()?null:System.getenv(envName);
            final String token=envToken!=null&&!envToken.isBlank()?envToken.strip():getConfig().getString("network.bot-token","").strip();
            if(token.isBlank()||guild.isBlank())getLogger().warning("Configure network.bot-token (or the token environment variable) and guild ID before connecting.");
            else worker.execute(()->{try{
                JDA connection=JDABuilder.createDefault(token).enableIntents(GatewayIntent.MESSAGE_CONTENT,GatewayIntent.GUILD_MEMBERS).addEventListeners(new Gateway()).build();
                if(stopping.get()){connection.shutdownNow();return;}jda=connection;
                connection.awaitReady();if(stopping.get())return;readyForStatus=true;main(this::statusTick);
                Guild target=connection.getGuildById(guild);
                if(target!=null){
                    target.upsertCommand(Commands.slash("link","Link your Minecraft account").addOption(OptionType.STRING,"code","Your private Minecraft verification code",true)).queue();
                    target.upsertCommand(Commands.slash("history","Staff: player moderation history").addOption(OptionType.STRING,"player","Minecraft UUID",true)).queue();
                    target.upsertCommand(Commands.slash("case","Staff: inspect a moderation case").addOption(OptionType.STRING,"id","Case ID",true)).queue();
                    target.upsertCommand(Commands.slash("notifications","Toggle a notification role").addOption(OptionType.STRING,"type","Notification type",true)).queue();
                    target.upsertCommand(Commands.slash("ticket","Open a private support ticket").addOption(OptionType.STRING,"reason","Brief reason",true)).queue();
                    target.upsertCommand(Commands.slash("close-ticket","Close your support ticket")).queue();
                }
                else getLogger().warning("Configured Discord guild not found.");
            }catch(Exception ex){getLogger().warning("Discord connection failed: "+ex.getClass().getSimpleName());}});
        }
        Bukkit.getScheduler().runTaskTimer(this,this::statusTick,100L,Math.max(15,getConfig().getLong("status.interval-seconds",60))*20L);
        Bukkit.getScheduler().runTaskTimer(this,()->Bukkit.getOnlinePlayers().forEach(this::sync),200L,1200L);
    }
    @Override public void onDisable(){
        stopping.set(true);JDA conn=jda;
        if(conn!=null){
            try{TextChannel ch=channel("server-status");if(enabled("server-status")&&ch!=null&&!statusMessage.isBlank()){
                ch.editMessageById(statusMessage,statusLine("Offline",0,Bukkit.getMaxPlayers())).setAllowedMentions(Collections.emptyList()).submit().get(3,TimeUnit.SECONDS);
            }}catch(Exception ex){getLogger().warning("Could not publish shutdown status; last update timestamp remains visible.");}
            conn.shutdownNow();
        }
        Bukkit.getServicesManager().unregisterAll(this);worker.shutdownNow();
        if(store!=null)try{store.close();}catch(Exception ignored){}
    }
    private boolean enabled(String key){return flags.getOrDefault(key,false);}
    private TextChannel channel(String route){
        JDA conn=jda;String id=routes.getOrDefault(route,"");if(conn==null||id.isBlank())return null;
        try{TextChannel c=conn.getTextChannelById(id);return c!=null&&c.getGuild().getId().equals(guild)?c:null;}catch(IllegalArgumentException ex){return null;}
    }
    private void main(Runnable r){if(!stopping.get())Bukkit.getScheduler().runTask(this,r);}
    private void async(Runnable r){if(!stopping.get())try{worker.execute(r);}catch(RejectedExecutionException ignored){}}
    private String trim(String s,int n){return s==null?"":s.substring(0,Math.min(n,s.length()));}
    private String clean(String s){return s.replace("@","@\u200b");}
    private void send(String route,String message){TextChannel c=channel(route);if(c!=null)c.sendMessage(trim(clean(message),1900)).setAllowedMentions(Collections.emptyList()).queue(null,e->getLogger().warning("Discord send failed: "+route));}
    @Override public void publish(String route,String title,Map<String,String> fields){
        String flag=switch(route){case "seasons"->"events";case "account-links"->"linking";default->route;};
        if(!enabled(flag))return;
        TextChannel c=channel(route);if(c==null)return;
        EmbedBuilder e=new EmbedBuilder().setTitle(trim(clean(title),256)).setColor(0x7950B8).setFooter(server);
        int count=0;for(var field:fields.entrySet()){if(++count>10)break;e.addField(trim(clean(field.getKey()),100),trim(clean(String.valueOf(field.getValue())),400),false);}
        c.sendMessageEmbeds(e.build()).setAllowedMentions(Collections.emptyList()).queue(null,err->getLogger().warning("Discord embed failed: "+route));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void chat(AsyncChatEvent e){
        if(!enabled("chat"))return;
        // Essentials public chat is handled by the explicit channel-aware adapter, never twice.
        if(Bukkit.getPluginManager().isPluginEnabled("EssentialsChat"))return;
        if(!getConfig().getBoolean("chat.paper-public-enabled",true))return;
        UUID id=e.getPlayer().getUniqueId();
        String message=PlainTextComponentSerializer.plainText().serialize(e.originalMessage());
        String name=e.getPlayer().getName();
        Set<UUID> recipients=new HashSet<>();
        for(var audience:e.viewers())if(audience instanceof Player viewer)recipients.add(viewer.getUniqueId());
        main(()->{
            Player player=Bukkit.getPlayer(id);if(player==null||!publicMode(player))return;
            // A restricted recipient set must never be forwarded to a public Discord channel.
            for(Player online:Bukkit.getOnlinePlayers())if(!recipients.contains(online.getUniqueId()))return;
            publicChat(id,name,message);
        });
    }
    private boolean publicMode(Player player){
        try{
            Plugin factions=Bukkit.getPluginManager().getPlugin("ValkyriaFactions");
            if(factions!=null&&factions.isEnabled()){
                Object svc=factions.getClass().getMethod("factions").invoke(factions);
                if(!"PUBLIC".equals(String.valueOf(svc.getClass().getMethod("chatMode",UUID.class).invoke(svc,player.getUniqueId()))))return false;
            }
            Plugin chats=Bukkit.getPluginManager().getPlugin("ValkyriaChats");
            if(chats!=null&&chats.isEnabled()){
                Object mode=chats.getClass().getMethod("getChannelMode",Player.class).invoke(chats,player);
                if("LOCAL".equals(String.valueOf(mode)))return false;
            }
            return !muted(player.getUniqueId())&&!vanished(player.getUniqueId());
        }catch(Exception ex){return false;}
    }
    private boolean vanished(UUID id){
        Plugin staff=Bukkit.getPluginManager().getPlugin("ValkyriaStaff");
        if(staff==null||!staff.isEnabled())return false;
        try{Class<?> api=Class.forName("gg.mira.staff.MiraStaffPlugin$StaffApi",true,staff.getClass().getClassLoader());
            Object svc=Bukkit.getServicesManager().load(api);return svc==null||Boolean.TRUE.equals(api.getMethod("isVanished",UUID.class).invoke(svc,id));
        }catch(Exception ex){return true;}
    }
    @EventHandler public void join(PlayerJoinEvent e){sync(e.getPlayer());}
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(command.getName().equals("vdiscord")){
            if(!sender.hasPermission("valkyriadiscord.admin"))return true;
            if(args.length>=4&&args[0].equalsIgnoreCase("purchase")){
                if(!(sender instanceof ConsoleCommandSender)){sender.sendMessage("Console only.");return true;}
                String player=args[1],id=args[2],pack=String.join(" ",Arrays.copyOfRange(args,3,args.length));
                if(!enabled("store-logs")||channel("store-logs")==null||!id.matches("[A-Za-z0-9_.:-]{1,128}")){sender.sendMessage("Store notifications unavailable or invalid transaction ID.");return true;}
                async(()->{try{
                    if(!store.reservePurchase(id))return;
                    TextChannel ch=channel("store-logs");if(ch==null){store.purchaseResult(id,false);return;}
                    EmbedBuilder embed=new EmbedBuilder().setTitle("Store purchase").addField("Player",trim(clean(player),256),false).addField("Transaction",id,false).addField("Package",trim(clean(pack),500),false).setFooter(server);
                    ch.sendMessageEmbeds(embed.build()).setAllowedMentions(Collections.emptyList()).queue(v->async(()->purchaseResult(id,true)),err->async(()->purchaseResult(id,false)));
                }catch(Exception ex){getLogger().warning("Store notification failed: "+ex.getClass().getSimpleName());}});return true;
            }
            if(args.length>0&&args[0].equalsIgnoreCase("test")){send("bot-logs","ValkyriaDiscord test from "+server);sender.sendMessage("Test submitted to configured bot-logs channel.");}
            else if(args.length>0&&args[0].equalsIgnoreCase("sync")){Bukkit.getOnlinePlayers().forEach(this::sync);sender.sendMessage("Online rank sync requested.");}
            else sender.sendMessage("Discord: "+(jda==null?"not connected":jda.getStatus().name())+" | "+server);
            return true;
        }
        if(!(sender instanceof Player p))return true;
        UUID id=p.getUniqueId();String action=args.length==0?"status":args[0].toLowerCase(Locale.ROOT);
        if(!enabled("linking")){p.sendMessage("Account linking is disabled.");return true;}
        long ttl=Math.max(30,Math.min(600,getConfig().getLong("linking.code-expiry-seconds",300)))*1000;
        async(()->{try{
            String dc=store.discord(id);
            switch(action){
                case "link"->{if(dc!=null){main(()->p.sendMessage("Already linked. Unlink first."));return;}
                    String code=codes.issue(id,System.currentTimeMillis(),ttl);main(()->p.sendMessage("Private code: "+code+" — use /link in the official Discord. Never share this code."));}
                case "unlink"->{codes.invalidate(id);String old=store.unlink(id);if(old!=null)main(()->removeRoles(old));main(()->p.sendMessage(old==null?"Not linked.":"Account unlinked."));}
                case "status"->main(()->p.sendMessage(dc==null?"Not linked. Use /discord link.":"Discord account linked."));
                default->main(()->p.sendMessage("/discord <link|status|unlink>"));
            }
        }catch(Exception ex){main(()->p.sendMessage("Account service unavailable."));}});
        return true;
    }
    private final class Gateway extends ListenerAdapter {
        @Override public void onSlashCommandInteraction(SlashCommandInteractionEvent e){
            if(e.getGuild()==null||!e.getGuild().getId().equals(guild))return;
            if(e.getName().equals("history")||e.getName().equals("case")){moderationLookup(e);return;}
            if(e.getName().equals("notifications")){notification(e);return;}
            if(e.getName().equals("ticket")||e.getName().equals("close-ticket")){ticket(e);return;}
            if(!e.getName().equals("link")||!enabled("linking"))return;
            String user=e.getUser().getId();long now=System.currentTimeMillis();Long previous=attempts.put(user,now);
            attempts.entrySet().removeIf(x->now-x.getValue()>60000);
            if(previous!=null&&now-previous<5000){e.reply("Try again in a few seconds.").setEphemeral(true).queue();return;}
            String code=e.getOption("code")==null?"":e.getOption("code").getAsString();
            e.deferReply(true).queue(hook->async(()->{try{
                if(store.minecraft(user)!=null){hook.editOriginal("This Discord account is already linked.").queue();return;}
                UUID id=codes.consume(code,now);
                if(id==null||!store.link(id,user)){hook.editOriginal("Invalid, expired or already used code.").queue();return;}
                hook.editOriginal("Account linked successfully.").queue();
                publish("account-links","Account linked",Map.of("Minecraft UUID",id.toString(),"Discord ID",user));
                main(()->{Player p=Bukkit.getPlayer(id);if(p!=null)sync(p);});
            }catch(Exception ex){hook.editOriginal("Account service unavailable.").queue();}}));
        }
        @Override public void onMessageReceived(MessageReceivedEvent e){
            if(!enabled("chat")||!e.isFromGuild()||!e.getGuild().getId().equals(guild)||e.getAuthor().isBot()||e.isWebhookMessage()||!e.getChannel().getId().equals(routes.get("chat")))return;
            String id=e.getAuthor().getId(),name=trim(chatLiteral(e.getMember()!=null?e.getMember().getEffectiveName():e.getAuthor().getName()),100),message=trim(chatLiteral(e.getMessage().getContentDisplay()),500);
            if(message.isBlank()||message.startsWith("/")||message.startsWith("!"))return;
            long now=System.currentTimeMillis();Long previous=chatTimes.put(id,now);chatTimes.entrySet().removeIf(x->now-x.getValue()>60000);if(previous!=null&&now-previous<1000)return;
            async(()->{try{UUID mc=store.minecraft(id);
                main(()->{if(mc==null&&getConfig().getBoolean("linking.require-linked-chat",true))return;
                    if(mc!=null&&muted(mc))return;
                    Bukkit.broadcast(Component.text("[Discord] ",net.kyori.adventure.text.format.NamedTextColor.DARK_PURPLE).append(Component.text(name,net.kyori.adventure.text.format.NamedTextColor.LIGHT_PURPLE)).append(Component.text(" » ",net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY)).append(Component.text(message,net.kyori.adventure.text.format.NamedTextColor.WHITE)));});
            }catch(Exception ex){getLogger().warning("Incoming Discord chat lookup failed: "+ex.getClass().getSimpleName());}});
        }
    }
    private boolean muted(UUID id){
        if(Bukkit.getPluginManager().getPlugin("ValkyriaPunishments")==null&&Bukkit.getPluginManager().getPlugin("MiraPunishments")==null)return false;
        try{Class<?> api=pluginClass("ValkyriaPunishments","gg.mira.punishments.MiraPunishmentsPlugin$PunishmentApi");Object svc=Bukkit.getServicesManager().load(api);return svc==null||Boolean.TRUE.equals(api.getMethod("isMuted",UUID.class).invoke(svc,id))||Boolean.TRUE.equals(api.getMethod("isBanned",UUID.class).invoke(svc,id));}catch(Exception ex){return true;}
    }
    private Class<?> pluginClass(String name,String type)throws Exception{
        Plugin p=Bukkit.getPluginManager().getPlugin(name);if(p==null&&name.startsWith("Valkyria"))p=Bukkit.getPluginManager().getPlugin("Mira"+name.substring(8));if(p==null)throw new ClassNotFoundException(name);
        return Class.forName(type,true,p.getClass().getClassLoader());
    }
    private Map<String,String> rankRoles(){
        Map<String,String> m=new LinkedHashMap<>();for(String rank:List.of("hestia","hermes","demeter","artemis","apollo","ares","athena","poseidon","zeus")){
            String id=getConfig().getString("roles.ranks."+rank,"");if(!id.isBlank())m.put(rank,id);
        }return m;
    }
    private void sync(Player p){
        if(!enabled("rank-sync")||jda==null)return;
        UUID uuid=p.getUniqueId();Map<String,String> roles=rankRoles();String rank=null;
        for(String r:roles.keySet())if(p.hasPermission("group."+r))rank=r;
        String wanted=rank==null?null:roles.get(rank),verified=getConfig().getString("roles.verified","");
        async(()->{try{String id=store.discord(uuid);if(id!=null)applyRoles(id,new HashSet<>(roles.values()),wanted,verified);}catch(Exception ignored){}});
    }
    private void removeRoles(String id){Set<String> managed=new HashSet<>(rankRoles().values());String v=getConfig().getString("roles.verified","");if(!v.isBlank())managed.add(v);applyRoles(id,managed,null,"");}
    private void applyRoles(String id,Set<String> managed,String desired,String verified){
        JDA conn=jda;if(conn==null)return;Guild g=conn.getGuildById(guild);if(g==null)return;
        g.retrieveMemberById(id).queue(member->{
            Set<String> wanted=new HashSet<>();if(desired!=null)wanted.add(desired);if(!verified.isBlank())wanted.add(verified);
            List<Role> add=new ArrayList<>(),remove=new ArrayList<>();
            for(String rid:wanted){Role r=g.getRoleById(rid);if(r!=null&&!r.isManaged()&&g.getSelfMember().canInteract(r)&&!member.getRoles().contains(r))add.add(r);}
            for(Role r:member.getRoles())if(managed.contains(r.getId())&&!wanted.contains(r.getId())&&!r.isManaged()&&g.getSelfMember().canInteract(r))remove.add(r);
            if(!add.isEmpty()||!remove.isEmpty())g.modifyMemberRoles(member,add,remove).queue(null,err->getLogger().warning("Role sync failed"));
        },err->{});
    }
    private String statusLine(String state,int players,int max){
        String display=getConfig().getString("servers."+server+".display-name",server);
        String mark=switch(state){case "Online"->"🟢";case "Maintenance"->"🟠";case "Offline"->"🔴";default->"⚪";};
        return "**"+clean(display)+" — Server status**\n"+mark+" **"+state+"**\nPlayers: "+players+"/"+max+"\nLast updated: <t:"+(System.currentTimeMillis()/1000)+":R>\nIf updates stop, the server or Discord connection may be unavailable.";
    }
    private void statusTick(){
        if(stopping.get())return;
        String state="Online";
        try{
            Class<?> api=pluginClass("ValkyriaCore","com.mira.core.api.MaintenanceService");Object svc=coreService("maintenance");
            if(svc==null)throw new IllegalStateException();
            boolean active=(boolean)api.getMethod("enabled").invoke(svc);String next=Boolean.toString(active);
            if(lastMaintenance!=null&&!lastMaintenance.equals(next))publish("maintenance",active?"Maintenance enabled":"Maintenance ended",Map.of("Server",server));
            lastMaintenance=next;state=active?"Maintenance":"Online";
        }catch(Exception ignored){state="Unknown";}
        int count=0;for(Player player:Bukkit.getOnlinePlayers())if(!vanished(player.getUniqueId()))count++;
        statusText=statusLine(state,count,Bukkit.getMaxPlayers());
        if(!enabled("server-status")||!readyForStatus||!statusBusy.compareAndSet(false,true))return;
        TextChannel ch=channel("server-status");if(ch==null){statusBusy.set(false);return;}
        if(statusMessage.isBlank())createStatus(ch);
        else ch.editMessageById(statusMessage,statusText).setAllowedMentions(Collections.emptyList()).queue(m->statusBusy.set(false),err->{
            if(err instanceof net.dv8tion.jda.api.exceptions.ErrorResponseException ex&&ex.getErrorResponse()==net.dv8tion.jda.api.requests.ErrorResponse.UNKNOWN_MESSAGE)createStatus(ch);
            else{statusBusy.set(false);getLogger().warning("Server status update failed");}
        });
        JDA conn=jda;if(conn!=null)conn.getPresence().setActivity(net.dv8tion.jda.api.entities.Activity.playing(server+" | "+count+" online"));
    }
    private void createStatus(TextChannel ch){
        if(stopping.get()){statusBusy.set(false);return;}
        ch.sendMessage(statusText).setAllowedMentions(Collections.emptyList()).queue(m->{statusMessage=m.getId();main(()->{getConfig().set("status.message-id",statusMessage);saveConfig();});statusBusy.set(false);},err->{statusBusy.set(false);getLogger().warning("Server status creation failed");});
    }
    private Object coreService(String name)throws Exception{
        Class<?> provider=pluginClass("ValkyriaCore","com.mira.core.api.MiraCoreProvider");
        Object core=provider.getMethod("require").invoke(null);
        Class<?> api=pluginClass("ValkyriaCore","com.mira.core.api.MiraCore");
        return api.getMethod(name).invoke(core);
    }
    private void auditTick(){
        if(!enabled("staff-audit"))return;
        try{
            Object svc=coreService("audit");Class<?> api=pluginClass("ValkyriaCore","com.mira.core.api.AuditService");
            List<?> entries=(List<?>)api.getMethod("recent",int.class).invoke(svc,100);
            List<?> ordered=new ArrayList<>(entries);Collections.reverse(ordered);
            for(Object entry:ordered){
                String key=entry.toString();if(!auditSeen.add(key))continue;
                if(auditStarted&&channel("staff-audit")!=null){
                    Map<String,String> fields=new LinkedHashMap<>();
                    for(String f:List.of("time","source","action","actorName","target"))fields.put(f,String.valueOf(entry.getClass().getMethod(f).invoke(entry)));
                    publish("staff-audit","Staff audit",fields);
                }
            }
            auditStarted=true;
            while(auditSeen.size()>1000)auditSeen.remove(auditSeen.iterator().next());
        }catch(Exception ex){getLogger().fine("Audit integration unavailable");}
    }
    private void leaderboardTick(){
        if(!enabled("leaderboard")||channel("leaderboard")==null)return;
        try{
            var zone=java.time.ZoneId.of(getConfig().getString("leaderboard.timezone","Australia/Brisbane"));
            var now=java.time.ZonedDateTime.now(zone);
            var week=now.toLocalDate().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).toString();
            if(week.equals(leaderboardWeek)||now.getDayOfWeek().getValue()<getConfig().getInt("leaderboard.day",7)||now.getHour()<getConfig().getInt("leaderboard.hour",18))return;
            Plugin f=Bukkit.getPluginManager().getPlugin("ValkyriaFactions");if(f==null)f=Bukkit.getPluginManager().getPlugin("MiraFactions");if(f==null)return;
            Object fs=f.getClass().getMethod("factions").invoke(f), land=f.getClass().getMethod("landValue").invoke(f);
            Collection<?> all=(Collection<?>)fs.getClass().getMethod("all").invoke(fs);
            record Entry(String id,String name,double value){}
            List<Entry> rows=new ArrayList<>();
            for(Object faction:all){
                String id=String.valueOf(faction.getClass().getMethod("id").invoke(faction));
                String name=String.valueOf(faction.getClass().getMethod("name").invoke(faction));
                double value=((Number)land.getClass().getMethod("value",faction.getClass()).invoke(land,faction)).doubleValue();
                if(Double.isFinite(value))rows.add(new Entry(id,name,value));
            }
            rows.sort(Comparator.comparingDouble(Entry::value).reversed().thenComparing(Entry::id));
            Map<String,String> fields=new LinkedHashMap<>();int i=0;
            for(Entry row:rows.subList(0,Math.min(10,rows.size()))){
                int rank=++i,old=getConfig().getInt("leaderboard.previous."+row.id(),0);
                String change=old==0?"NEW":old==rank?"—":old>rank?"▲ "+(old-rank):"▼ "+(rank-old);
                fields.put("#"+rank+" "+row.name(),String.format(Locale.US,"$%,.0f · %s",row.value(),change));
            }
            if(fields.isEmpty())fields.put("Standings","No factions.");
            publish("leaderboard","Weekly F Top — "+week,fields);
            getConfig().set("leaderboard.previous",null);i=0;for(Entry row:rows)getConfig().set("leaderboard.previous."+row.id(),++i);
            leaderboardWeek=week;getConfig().set("leaderboard.last-week",week);saveConfig();
        }catch(Exception ex){getLogger().warning("F Top snapshot unavailable: "+ex.getClass().getSimpleName());}
    }
    private void moderationLookup(SlashCommandInteractionEvent e){
        String channelId=routes.getOrDefault("punishments","");
        List<String> allowed=getConfig().getStringList("moderation.staff-role-ids");
        if(!enabled("punishments")||!e.getChannel().getId().equals(channelId)||e.getMember()==null||e.getMember().getRoles().stream().noneMatch(role->allowed.contains(role.getId()))){e.reply("Not authorised.").setEphemeral(true).queue();return;}
        String input=e.getOption(e.getName().equals("case")?"id":"player").getAsString();
        e.deferReply(true).queue(hook->main(()->{
            try{
                Class<?> api=pluginClass("ValkyriaPunishments","gg.mira.punishments.MiraPunishmentsPlugin$PunishmentApi");
                Object svc=Bukkit.getServicesManager().load(api);if(svc==null)throw new IllegalStateException();
                List<?> cases=e.getName().equals("case")?((Optional<?>)api.getMethod("caseById",String.class).invoke(svc,input)).stream().toList():(List<?>)api.getMethod("history",UUID.class).invoke(svc,UUID.fromString(input));
                StringBuilder out=new StringBuilder();
                for(Object item:cases.subList(0,Math.min(8,cases.size()))){
                    for(String field:List.of("id","playerName","type","staff","reason","createdAt","expiresAt","revoked"))out.append(field).append(": ").append(item.getClass().getMethod(field).invoke(item)).append(" | ");
                    out.append("\n");
                }
                hook.editOriginal(trim(clean(out.length()==0?"No matching cases.":out.toString()),1900)).setAllowedMentions(Collections.emptyList()).queue();
            }catch(Exception ex){hook.editOriginal("Lookup unavailable. History requires a Minecraft UUID.").queue();}
        }));
    }
    private void notification(SlashCommandInteractionEvent e){
        if(e.getMember()==null||!enabled("notifications")){e.reply("Notifications unavailable.").setEphemeral(true).queue();return;}
        String type=e.getOption("type").getAsString().toLowerCase(Locale.ROOT);
        if(!Set.of("announcements","events","giveaways","seasons").contains(type)){e.reply("Choose announcements, events, giveaways or seasons.").setEphemeral(true).queue();return;}
        String id=getConfig().getString("roles.notifications."+type,"");
        Role role=id.isBlank()?null:e.getGuild().getRoleById(id);
        if(role==null||role.isPublicRole()||rankRoles().containsValue(id)||getConfig().getStringList("moderation.staff-role-ids").contains(id)||getConfig().getStringList("tickets.staff-role-ids").contains(id)||id.equals(getConfig().getString("roles.verified"))||role.isManaged()||!e.getGuild().getSelfMember().canInteract(role)||role.hasPermission(net.dv8tion.jda.api.Permission.ADMINISTRATOR,net.dv8tion.jda.api.Permission.MANAGE_ROLES)){e.reply("Role unavailable.").setEphemeral(true).queue();return;}
        boolean remove=e.getMember().getRoles().contains(role);
        e.deferReply(true).queue(hook->(remove?e.getGuild().removeRoleFromMember(e.getMember(),role):e.getGuild().addRoleToMember(e.getMember(),role)).queue(v->hook.editOriginal(remove?"Notifications disabled.":"Notifications enabled.").queue(),err->hook.editOriginal("Role update failed.").queue()));
    }
    private final Set<String> ticketBusy=ConcurrentHashMap.newKeySet();
    private void ticket(SlashCommandInteractionEvent e){
        if(!enabled("tickets")||e.getMember()==null){e.reply("Tickets unavailable.").setEphemeral(true).queue();return;}
        Guild g=e.getGuild();String uid=e.getUser().getId();
        String categoryId=getConfig().getString("tickets.category-id","");
        var category=categoryId.isBlank()?null:g.getCategoryById(categoryId);
        List<String> staffIds=getConfig().getStringList("tickets.staff-role-ids");
        var staffRoles=staffIds.stream().map(g::getRoleById).filter(Objects::nonNull).filter(role->!role.isPublicRole()).toList();
        if(category==null||staffRoles.isEmpty()){e.reply("Ticket system not configured.").setEphemeral(true).queue();return;}
        if(e.getName().equals("close-ticket")){
            TextChannel channel=g.getTextChannelById(e.getChannel().getId());
            if(channel==null||!categoryId.equals(channel.getParentCategoryId())||channel.getTopic()==null||!channel.getTopic().matches("valkyria-ticket:[0-9]+")){e.reply("Not a support ticket.").setEphemeral(true).queue();return;}
            boolean owner=channel.getTopic().equals("valkyria-ticket:"+uid),staff=e.getMember().getRoles().stream().anyMatch(staffRoles::contains);
            if(!owner&&!staff){e.reply("Not authorised.").setEphemeral(true).queue();return;}
            if(!ticketBusy.add("close:"+channel.getId())){e.reply("Ticket closure already in progress.").setEphemeral(true).queue();return;}
            e.deferReply(true).queue(hook->async(()->{
                try{
                    java.nio.file.Path dir=getDataFolder().toPath().resolve("ticket-transcripts");java.nio.file.Files.createDirectories(dir);
                    java.nio.file.Path file=dir.resolve(channel.getId()+".txt");
                    StringBuilder transcript=new StringBuilder("Ticket "+channel.getId()+" | closed by "+uid+"\\n");
                    // Limit retained history to the most recent 5000 messages; never delete on a failed retrieval.
                    var messages=channel.getIterableHistory().takeAsync(5000).get(90,TimeUnit.SECONDS);
                    messages=new ArrayList<>(messages);Collections.reverse(messages);
                    for(var msg:messages){
                        transcript.append(msg.getTimeCreated()).append(" | ").append(msg.getAuthor().getId()).append(" | ").append(msg.getContentRaw()).append("\\n");
                        for(var attachment:msg.getAttachments())transcript.append("Attachment: ").append(attachment.getFileName()).append(" | ").append(attachment.getUrl()).append("\\n");
                    }
                    java.nio.file.Path temp=java.nio.file.Files.createTempFile(dir,"ticket-",".tmp");
                    java.nio.file.Files.writeString(temp,transcript.toString());
                    java.nio.file.Files.move(temp,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                    hook.editOriginal("Transcript saved. Closing ticket.").queue(v->channel.delete().reason("Ticket closed by "+uid).queue(ok->{ticketBusy.remove("close:"+channel.getId());publish("staff-audit","Ticket closed",Map.of("Channel",channel.getId(),"Closed by",uid));},err->ticketBusy.remove("close:"+channel.getId())),err->ticketBusy.remove("close:"+channel.getId()));
                }catch(Exception ex){ticketBusy.remove("close:"+channel.getId());hook.editOriginal("Transcript could not be saved. Ticket remains open.").queue();}
            }),err->ticketBusy.remove("close:"+channel.getId()));return;
        }
        if(category.getTextChannels().stream().anyMatch(ch->("valkyria-ticket:"+uid).equals(ch.getTopic()))||!ticketBusy.add(uid)){e.reply("You already have an open ticket.").setEphemeral(true).queue();return;}
        String reason=trim(e.getOption("reason").getAsString(),500);
        var view=net.dv8tion.jda.api.Permission.VIEW_CHANNEL;
        var send=net.dv8tion.jda.api.Permission.MESSAGE_SEND;
        var read=net.dv8tion.jda.api.Permission.MESSAGE_HISTORY;
        var access=EnumSet.of(view,send,read);
        var create=category.createTextChannel("ticket-"+uid).setTopic("valkyria-ticket:"+uid)
            .addPermissionOverride(g.getPublicRole(),Collections.emptySet(),EnumSet.of(view))
            .addPermissionOverride(e.getMember(),access,Collections.emptySet())
            .addPermissionOverride(g.getSelfMember(),EnumSet.of(view,send,read,net.dv8tion.jda.api.Permission.MANAGE_CHANNEL),Collections.emptySet());
        for(Role role:staffRoles)create.addPermissionOverride(role,access,Collections.emptySet());
        e.deferReply(true).queue(hook->create.queue(ch->{
            ticketBusy.remove(uid);ch.sendMessage("Support ticket opened by "+uid+"\nReason: "+clean(reason)+"\nUse /close-ticket to close.").setAllowedMentions(Collections.emptyList()).queue();
            hook.editOriginal("Ticket created: <#"+ch.getId()+">").queue();
        },err->{ticketBusy.remove(uid);hook.editOriginal("Ticket creation failed.").queue();}),err->ticketBusy.remove(uid));
    }
    @Override public void publicChat(UUID player,String name,String message){
        if(!enabled("chat")||player==null||name==null||message==null||message.isBlank())return;
        main(()->{Player online=Bukkit.getPlayer(player);if(online!=null&&publicMode(online))send("chat",discordMarkdown(styledName(online))+": "+discordMarkdown(chatLiteral(message)));});
    }
    static String chatLiteral(String value){
        if(value==null)return "";
        return value.replaceAll("(?i)§[0-9a-fk-orx]","").replace('§',' ').replaceAll("[\\p{Cc}\\p{Cf}]"," ").strip();
    }
    static String discordMarkdown(String value){
        StringBuilder out=new StringBuilder();
        for(char c:value.toCharArray()){
            if("\\*_~|>[]".indexOf(c)>=0||c==96)out.append('\\');
            out.append(c);
        }
        return out.toString();
    }
    private String styledName(Player p){
        String display=chatLiteral(p.getDisplayName());
        if(display.isBlank())display=p.getName();
        try{
            var lp=Bukkit.getPluginManager().getPlugin("LuckPerms");
            if(lp==null||!lp.isEnabled())return display;
            var loader=lp.getClass().getClassLoader();
            Class<?> provider=Class.forName("net.luckperms.api.LuckPermsProvider",true,loader);
            Class<?> api=Class.forName("net.luckperms.api.LuckPerms",true,loader);
            Class<?> adapter=Class.forName("net.luckperms.api.platform.PlayerAdapter",true,loader);
            Class<?> meta=Class.forName("net.luckperms.api.cacheddata.CachedMetaData",true,loader);
            Object luck=provider.getMethod("get").invoke(null);
            Object playerAdapter=api.getMethod("getPlayerAdapter",Class.class).invoke(luck,Player.class);
            Object cached=adapter.getMethod("getMetaData",Object.class).invoke(playerAdapter,p);
            String prefix=chatLiteral(legacyMeta((String)meta.getMethod("getPrefix").invoke(cached)));
            String suffix=chatLiteral(legacyMeta((String)meta.getMethod("getSuffix").invoke(cached)));
            if(!prefix.isBlank()&&!display.startsWith(prefix))display=prefix+" "+display;
            if(!suffix.isBlank()&&!display.endsWith(suffix))display=display+" "+suffix;
        }catch(ReflectiveOperationException|RuntimeException ex){getLogger().fine("LuckPerms chat metadata unavailable; using display name.");}
        return display;
    }
    private static String legacyMeta(String value){
        if(value==null)return "";
        return value.replaceAll("(?i)&#[0-9a-f]{6}","").replaceAll("(?i)&[0-9a-fk-orx]","");
    }
    private void purchaseResult(String id,boolean delivered){try{store.purchaseResult(id,delivered);}catch(Exception ex){getLogger().warning("Unable to persist purchase result");}}
    private void offlineSync(){
        if(!enabled("rank-sync")||jda==null)return;
        Plugin lp=Bukkit.getPluginManager().getPlugin("LuckPerms");if(lp==null)return;
        Map<String,String> roles=rankRoles();String verified=getConfig().getString("roles.verified","");
        async(()->{try{
            ClassLoader loader=lp.getClass().getClassLoader();
            Class<?> provider=Class.forName("net.luckperms.api.LuckPermsProvider",true,loader);
            Class<?> api=Class.forName("net.luckperms.api.LuckPerms",true,loader);
            Class<?> manager=Class.forName("net.luckperms.api.model.user.UserManager",true,loader);
            Class<?> user=Class.forName("net.luckperms.api.model.user.User",true,loader);
            Object um=api.getMethod("getUserManager").invoke(provider.getMethod("get").invoke(null));
            for(var link:store.links().entrySet()){
                if(stopping.get())return;
                try{
                    Object account=((CompletableFuture<?>)manager.getMethod("loadUser",UUID.class).invoke(um,link.getKey())).get(5,TimeUnit.SECONDS);
                    String primary=String.valueOf(user.getMethod("getPrimaryGroup").invoke(account)).toLowerCase(Locale.ROOT);
                    if(!roles.containsKey(primary))continue;
                    if(!link.getValue().equals(store.discord(link.getKey())))continue;
                    applyRoles(link.getValue(),new HashSet<>(roles.values()),roles.get(primary),verified);
                }catch(Exception ex){getLogger().fine("Offline rank lookup unavailable");}
            }
        }catch(Exception ex){getLogger().warning("Offline rank sync unavailable");}});
    }
    private void bindEvents(){
        bind("ValkyriaPunishments","gg.mira.punishments.api.event.PunishmentIssuedEvent","punishments","Punishment issued","punishment",List.of("id","playerName","type","staff","reason","expiresAt"));
        bind("ValkyriaPunishments","gg.mira.punishments.api.event.PunishmentRevokedEvent","punishments","Punishment revoked","punishment",List.of("id","playerName","type","staff","reason","revokedBy"));
        bind("ValkyriaPunishments","gg.mira.punishments.api.event.PunishmentExpiredEvent","punishments","Punishment expired","punishment",List.of("id","playerName","type","reason"));
        bind("ValkyriaReports","gg.mira.reports.api.event.ReportCreatedEvent","reports","Report created","report",List.of("id","reporterName","targetName","reason","status"));
        bind("ValkyriaReports","gg.mira.reports.api.event.ReportStatusChangeEvent","reports","Report updated","report",List.of("id","status"));
        bind("ValkyriaOutposts","gg.mira.outposts.api.event.OutpostCapturedEvent","events","Outpost captured","outpost",List.of("id","ownerName","channel"));
        bind("ValkyriaSeasons","com.mira.seasons.api.event.MiraSeasonStartedEvent","seasons","Season started",null,List.of("seasonId","displayName"));
        bind("ValkyriaSeasons","com.mira.seasons.api.event.MiraSeasonEndedEvent","seasons","Season ended",null,List.of("seasonId","displayName","reason"));
    }
    @SuppressWarnings("unchecked") private void bind(String plugin,String name,String route,String title,String accessor,List<String> fields){
        if(!enabled(route.equals("seasons")?"events":route))return;
        try{Class<? extends Event> type=(Class<? extends Event>)pluginClass(plugin,name).asSubclass(Event.class);
            Bukkit.getPluginManager().registerEvent(type,this,EventPriority.MONITOR,(listener,event)->{
                try{Object value=accessor==null?event:event.getClass().getMethod(accessor).invoke(event);
                    Map<String,String> values=new LinkedHashMap<>();for(String field:fields)try{values.put(field,String.valueOf(value.getClass().getMethod(field).invoke(value)));}catch(ReflectiveOperationException ignored){}
                    publish(route,title,values);
                }catch(Exception ex){getLogger().warning("Event integration failed: "+name);}
            },this,true);
        }catch(Exception ex){getLogger().info("Optional integration unavailable: "+name);}
    }
}
