package euphy.upo.sentrymechanicalarm.util;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.display.SoundData;
import com.tacz.guns.client.sound.GunSoundInstance;
import com.tacz.guns.config.client.SoundConfig;
import com.tacz.guns.init.ModSounds;
import com.tacz.guns.sound.SoundManager;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@OnlyIn(Dist.CLIENT)
public class ArmSoundHelper {

    private static java.lang.reflect.Field CONTROLLER_PROTOTYPES_FIELD;
    private static final FileToIdConverter TACZ_SOUNDS = new FileToIdConverter("tacz_sounds", ".ogg");
    private static final Map<ResourceLocation, ArrayDeque<GunSoundInstance>> SENTRY_TRACKED_SOUNDS = new HashMap<>();

    public static void playAnimationSound(ItemStack stack, Level level, Vec3 pos, String... animationNames) {
        Optional<GunDisplayInstance> displayOpt = TimelessAPI.getGunDisplay(stack);
        if (displayOpt.isEmpty()) {
            return;
        }
        GunDisplayInstance display = displayOpt.get();

        try {
            var stateMachine = display.getAnimationStateMachine();
            if (stateMachine == null) {
                return;
            }

            com.tacz.guns.api.client.animation.AnimationController controller = stateMachine.getAnimationController();
            if (controller == null) {
                return;
            }

            if (CONTROLLER_PROTOTYPES_FIELD == null) {
                CONTROLLER_PROTOTYPES_FIELD = com.tacz.guns.api.client.animation.AnimationController.class.getDeclaredField("prototypes");
                CONTROLLER_PROTOTYPES_FIELD.setAccessible(true);
            }

            @SuppressWarnings("unchecked")
            Map<String, com.tacz.guns.api.client.animation.ObjectAnimation> prototypes =
                    (Map<String, com.tacz.guns.api.client.animation.ObjectAnimation>) CONTROLLER_PROTOTYPES_FIELD.get(controller);

            if (prototypes == null) {
                return;
            }

            for (String animName : animationNames) {
                if (prototypes.containsKey(animName)) {
                    com.tacz.guns.api.client.animation.ObjectAnimation anim = prototypes.get(animName);

                    var soundChannel = anim.getSoundChannel();
                    if (soundChannel != null) {
                        net.minecraft.world.entity.decoration.ArmorStand dummyEntity =
                                new net.minecraft.world.entity.decoration.ArmorStand(level, pos.x, pos.y, pos.z);

                        dummyEntity.setPos(pos.x, pos.y, pos.z);
                        dummyEntity.xo = pos.x;
                        dummyEntity.yo = pos.y;
                        dummyEntity.zo = pos.z;
                        dummyEntity.xOld = pos.x;
                        dummyEntity.yOld = pos.y;
                        dummyEntity.zOld = pos.z;

                        double maxDuration = anim.getMaxEndTimeS();
                        // soundChannel.playSound(-0.01, maxDuration, dummyEntity, 64, 4.0f, 1.0f);
                        break;
                    }
                }
            }

        } catch (Exception e) {
            e.printStackTrace();
        }
    }


    public static boolean isSilenced(ItemStack stack) {
        IGun iGun = IGun.getIGunOrNull(stack);
        if (iGun == null) {
            return false;
        }
        ResourceLocation muzzleId = iGun.getAttachmentId(stack, AttachmentType.MUZZLE);

        return TimelessAPI.getCommonAttachmentIndex(muzzleId).map(index -> {
            if (index.getData() != null && index.getData().getModifier() != null) {
                return index.getData().getModifier().containsKey("silence");
            }
            return false;
        }).orElse(false);
    }

    public static void playFireSound(Level level, Vec3 pos, ItemStack stack, GunDisplayInstance display,
                                     float normalVolume, float silencedVolume) {
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return;

        boolean silenced = isSilenced(stack);
        SoundData sound = null;
        if (silenced) {
            sound = display.getSounds(SoundManager.SILENCE_3P_SOUND);
            if (sound == null) sound = display.getSounds(SoundManager.SILENCE_SOUND);
        }
        if (sound == null) sound = display.getSounds(SoundManager.SHOOT_3P_SOUND);
        if (sound == null) sound = display.getSounds(SoundManager.SHOOT_SOUND);
        if (sound == null) return;

        float multiplier = TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
                .map(index -> index.getGunData().getFireSound())
                .map(fireSound -> fireSound.getFireMultiplier())
                .orElse(1.0f);
        float volume = (silenced ? silencedVolume : normalVolume) * multiplier;
        float pitch = 1.0f + (level.random.nextFloat() - 0.5f) * 0.1f;
        playSentrySound(level, pos, sound, volume, pitch, 32, SoundConfig.HIGH_FREQUENCY_SOUND_CONCURRENCY_LIMIT.get());
    }

    public static void playSentrySound(Level level, Vec3 pos, SoundData sound, float volume, float pitch, int distance, int limit) {
        if (sound == null || sound.getSound() == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != level) return;

        ResourceLocation soundId = sound.getSound();
        var soundManager = mc.getSoundManager();
        boolean useTaczSound = mc.getResourceManager().getResource(TACZ_SOUNDS.idToFile(soundId)).isPresent();
        if (!useTaczSound && soundManager.getSoundEvent(soundId) == null) return;
        SoundEvent event = useTaczSound ? ModSounds.GUN.get() : SoundEvent.createVariableRangeEvent(soundId);

        Snowball source = new Snowball(level, pos.x, pos.y, pos.z);
        GunSoundInstance instance = new GunSoundInstance(
                event, SoundSource.PLAYERS, sound.resolveVolume(level.random, volume),
                sound.resolvePitch(level.random, pitch), source, distance, soundId, false, false, useTaczSound
        );

        if (limit > 0) {
            ArrayDeque<GunSoundInstance> sounds = SENTRY_TRACKED_SOUNDS.computeIfAbsent(soundId, id -> new ArrayDeque<>());
            sounds.removeIf(tracked -> !soundManager.isActive(tracked));
            while (sounds.size() >= limit) {
                sounds.removeFirst().setStop();
            }
            sounds.addLast(instance);
        }
        soundManager.play(instance);
    }

}
