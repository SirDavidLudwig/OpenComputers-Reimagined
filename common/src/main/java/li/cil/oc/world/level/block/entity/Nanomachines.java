package li.cil.oc.world.level.block.entity;

import dev.architectury.attachment.AttachmentRegistry;
import dev.architectury.attachment.AttachmentType;
import dev.architectury.extensions.injected.InjectedAttachmentHolderExtension;
import li.cil.oc.OpenComputers;
import li.cil.oc.core.component.Arguments;
import li.cil.oc.core.device.Packet;
import li.cil.oc.core.device.WirelessNetwork;
import li.cil.oc.world.item.UtilityItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.*;

public final class Nanomachines implements WirelessNetwork.Radio {
    static void register() {
        // Loading this class during startup registers the attachment before NeoForge freezes registries.
    }

    static final AttachmentType<CompoundTag> STATE = AttachmentRegistry.register(
            OpenComputers.id("nanomachines"),builder->builder.initializer(CompoundTag::new).persistent(CompoundTag.CODEC));
    private static final int CAPACITY=100000, SAFE=2, MAX=4;
    private static final List<String> EFFECTS=List.of("speed","haste","jump","vision","strength","resistance",
            "regeneration","waterBreathing","invisibility","fireResistance","slow","weakness",
            "hunger","glowing","slowFalling","magnet","particles","blindness");
    private final ServerPlayer player;
    private final CompoundTag state;
    private final WirelessNetwork air;
    private final UUID address;
    private final List<String> effects=new ArrayList<>(EFFECTS);
    private WirelessNetwork.Position position;
    private int inputs,port;
    private double power;
    private long nextCommand;

    private Nanomachines(ServerPlayer player, CompoundTag state, WirelessNetwork air) {
        this.player=player;
        this.state=state;
        this.air=air;
        address=state.read("id",net.minecraft.core.UUIDUtil.CODEC).orElseGet(UUID::randomUUID);
        Collections.shuffle(effects,new Random(state.getLongOr("seed",0)));
        power=Math.clamp(state.getDoubleOr("power",CAPACITY),0,CAPACITY);
        inputs=state.getIntOr("inputs",0)&((1<<EFFECTS.size())-1);
        if (Integer.bitCount(inputs)>MAX) inputs=0;
        port=Math.clamp(state.getIntOr("port",0),0,65535);
        move();
    }

    public static void install(ServerPlayer player,ItemStack stack) {
        var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        var tag=new CompoundTag();
        tag.putLong("seed",data.getLongOr("seed",player.getRandom().nextLong()));
        tag.store("id",net.minecraft.core.UUIDUtil.CODEC,UUID.randomUUID());
        STATE.set((InjectedAttachmentHolderExtension)player,tag);
        var grid=LevelComputers.grid(player.level());
        var old=grid.nanos.put(player,new Nanomachines(player,tag,grid.air(player.level())));
        if (old!=null) old.air.leave(old);
    }

    static void tick(ServerLevel level, WiredEntity.Grid grid) {
        grid.nanos.entrySet().removeIf(entry->{
            if (!entry.getKey().isRemoved() && level.players().contains(entry.getKey())) return false;
            entry.getValue().air.leave(entry.getValue());
            return true;
        });
        for (var player:level.players()) {
            var tag=STATE.get((InjectedAttachmentHolderExtension)player);
            if (tag!=null && tag.contains("seed") && !player.isRemoved()) grid.nanos.computeIfAbsent(player,
                    p->new Nanomachines(p,tag,grid.air(level))).update(level);
        }
    }

    private void move() {
        var pos=player.blockPosition();
        var next=new WirelessNetwork.Position(pos.getX(),pos.getY(),pos.getZ());
        if (next.equals(position)) return;
        if (position!=null) air.leave(this);
        position=next;
        air.join(this);
    }

    @Override public WirelessNetwork.Position position() { return position; }
    @Override public int range() { return 2; }
    @Override public boolean accepts(UUID destination,int channel) {
        return (destination==null || address.equals(destination)) && player.isAlive() && !player.isSpectator();
    }

    @Override public void receive(Packet packet,double distance) {
        var args=new Arguments(packet.data());
        long now=player.level().getGameTime();
        if (now<nextCommand || args.count()<5) return;
        try {
            if (!args.checkString(3).equals("nanomachines")) return;
            var reply=command(args);
            if (reply==null) return;
            nextCommand=now+1;
            if (port==0) return;
            var data=new Object[reply.length+1];
            data[0]="nanomachines";
            System.arraycopy(reply,0,data,1,reply.length);
            air.send(this,range(),Packet.create(address,null,port,new Arguments(data),0));
        } catch (IllegalArgumentException ignored) {
            // Malformed packets are ordinary modem traffic.
        }
    }

    private Object[] command(Arguments a) {
        var command=a.checkString(4);
        return switch (command) {
            case "setResponsePort" -> {
                port=Math.clamp(a.checkInteger(5),0,65535);
                state.putInt("port",port);
                yield new Object[]{"port",port};
            }
            case "getPowerState" -> new Object[]{"power",power,CAPACITY};
            case "getHealth" -> new Object[]{"health",player.getHealth(),player.getMaxHealth()};
            case "getHunger" -> new Object[]{"hunger",player.getFoodData().getFoodLevel(),player.getFoodData().getSaturationLevel()};
            case "getAge" -> new Object[]{"age",player.tickCount/20};
            case "getName" -> new Object[]{"name",player.getName().getString()};
            case "getExperience" -> new Object[]{"experience",player.experienceLevel};
            case "getTotalInputCount" -> new Object[]{"totalInputCount",effects.size()};
            case "getSafeActiveInputs" -> new Object[]{"safeActiveInputs",SAFE};
            case "getMaxActiveInputs" -> new Object[]{"maxActiveInputs",MAX};
            case "getInput","setInput" -> {
                int index=a.checkInteger(5);
                if (index<1 || index>effects.size()) yield new Object[]{"input","error"};
                int bit=1<<(index-1);
                if (command.equals("setInput")) {
                    int next=a.checkBoolean(6) ? inputs|bit : inputs&~bit;
                    if (Integer.bitCount(next)>MAX) yield new Object[]{"input","too many active inputs"};
                    state.putInt("inputs",inputs=next);
                }
                yield new Object[]{"input",index,(inputs&bit)!=0};
            }
            case "getActiveEffects" -> new Object[]{"effects","{"+String.join(",",active())+"}"};
            case "saveConfiguration" -> {
                for (int i=0;i<player.getInventory().getContainerSize();i++) {
                    var item=player.getInventory().getItem(i);
                    if (UtilityItem.is(item,UtilityItem.Kind.NANO) && !item.has(DataComponents.CUSTOM_DATA)) {
                        CustomData.update(DataComponents.CUSTOM_DATA,item,t->t.putLong("seed",state.getLongOr("seed",0)));
                        yield new Object[]{"saved",true};
                    }
                }
                yield new Object[]{"saved",false,"no nanomachines"};
            }
            default -> null;
        };
    }

    private List<String> active() {
        var result=new ArrayList<String>();
        if (power>0) for (int i=0;i<effects.size();i++) if ((inputs&(1<<i))!=0) result.add(effects.get(i));
        return result;
    }

    double charge(double budget,li.cil.oc.core.runtime.EnergyBuffer source) {
        double amount=Math.min(CAPACITY-power,budget);
        if (amount<=0 || !source.consume(amount)) return 0;
        state.putDouble("power",power+=amount);
        return amount;
    }

    private void update(ServerLevel level) {
        move();
        if (inputs==0 || power<=0 || player.isSpectator() || !player.isAlive()) return;
        int count=Integer.bitCount(inputs);
        if (!player.getAbilities().instabuild) state.putDouble("power",power=Math.max(0,power-count*0.5));
        if (level.getGameTime()%20!=0) return;
        if (count>SAFE && !player.getAbilities().instabuild) player.hurtServer(level,player.damageSources().magic(),count-SAFE);
        for (var name:active()) {
            var effect=switch (name) {
                case "speed" -> MobEffects.SPEED;
                case "haste" -> MobEffects.HASTE;
                case "jump" -> MobEffects.JUMP_BOOST;
                case "vision" -> MobEffects.NIGHT_VISION;
                case "strength" -> MobEffects.STRENGTH;
                case "resistance" -> MobEffects.RESISTANCE;
                case "regeneration" -> MobEffects.REGENERATION;
                case "waterBreathing" -> MobEffects.WATER_BREATHING;
                case "invisibility" -> MobEffects.INVISIBILITY;
                case "fireResistance" -> MobEffects.FIRE_RESISTANCE;
                case "slow" -> MobEffects.SLOWNESS;
                case "weakness" -> MobEffects.WEAKNESS;
                case "hunger" -> MobEffects.HUNGER;
                case "glowing" -> MobEffects.GLOWING;
                case "slowFalling" -> MobEffects.SLOW_FALLING;
                case "blindness" -> MobEffects.BLINDNESS;
                case "magnet" -> {
                    for (var item:level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            player.getBoundingBox().inflate(5))) item.setDeltaMovement(player.position().subtract(item.position()).scale(0.25));
                    yield null;
                }
                default -> {
                    level.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,player.getX(),player.getY()+1,player.getZ(),8,0.4,0.5,0.4,0.01);
                    yield null;
                }
            };
            if (effect!=null) player.addEffect(new MobEffectInstance(effect,name.equals("vision") ? 230 : 45,0,true,false));
        }
    }
}
