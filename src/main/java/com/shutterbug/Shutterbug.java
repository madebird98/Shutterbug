package com.shutterbug;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.shutterbug.gallery.GalleryCompat;
import com.shutterbug.gallery.GalleryScreen;
import com.shutterbug.gallery.MenuButtons;
import com.shutterbug.capture.BigCapture;
import com.shutterbug.gallery.CaptureSettingsScreen;
import com.shutterbug.gallery.DeathSettingsScreen;
import com.shutterbug.photo.PhotoMode;
import com.shutterbug.gallery.FolderSettingsScreen;
import com.shutterbug.gallery.UploadSettingsScreen;
import com.shutterbug.gallery.MetadataSettingsScreen;
import com.shutterbug.gallery.ScreenshotActions;
import com.shutterbug.gallery.SettingsScreen;
import com.shutterbug.gallery.ThumbnailCache;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import com.shutterbug.metadata.MetadataField;

import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

public class Shutterbug implements ClientModInitializer {
	public static volatile boolean isAdvancementScreenshot = false;
	public static int screenshotDelay = -1;
	/** Ticks until the death screenshot, -1 when none is coming. */
	public static int deathDelay = -1;
	/** The death message while a death screenshot is taken (for its metadata), otherwise null. */
	public static volatile String deathScreenshotMessage;
	/** Set while an event screenshot is grabbed ("Discovered Cherry Grove"), for its metadata. */
	public static volatile String eventScreenshotMessage;
	/** Set while a chat or tooltip screenshot is grabbed: what the details give as its type ("Chat", "Tooltip: ..."). */
	public static volatile String regionShotType;
	private static String pendingDeathMessage;
	public static ModConfig config;

	// Stores the name of the advancement until the delay finishes
	public static String pendingAdvancementName = null;

	// Gallery
	public static KeyMapping openGalleryKey;
	public static KeyMapping highResKey;
	public static KeyMapping panoramaKey;
	public static KeyMapping cleanKey;
	public static KeyMapping photoModeKey;
	public static KeyMapping photoControlKey;
	public static KeyMapping photoLockKey;
	public static KeyMapping chatShotKey;
	// Commands run while the chat screen is still open (chat closes itself right after), so the
	// command only sets this flag and the next client tick opens the gallery.
	private static volatile boolean openGalleryRequested = false;
	private static volatile boolean openSettingsRequested = false;

	public static void requestOpenGallery() {
		openGalleryRequested = true;
	}

	@Override
	public void onInitializeClient() {
		OldNames.moveOver(); // before the settings are read: files from before the rename to Shutterbug
		com.shutterbug.capture.ChatShot.register();
		config = ModConfig.load();

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("shutterbug", "main"));
		openGalleryKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.open_gallery", InputConstants.Type.KEYBOARD, InputConstants.KEY_G, category));
		highResKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.high_res", InputConstants.Type.KEYBOARD, InputConstants.KEY_F9, category));
		panoramaKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.panorama", InputConstants.Type.KEYBOARD, InputConstants.KEY_F10, category));
		cleanKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.clean", InputConstants.Type.KEYBOARD, InputConstants.KEY_F8, category));
		// F7: free in vanilla and in the mods it was tested with (Freecam has F4)
		photoModeKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.photo_mode", InputConstants.Type.KEYBOARD, InputConstants.KEY_F7, category));
		// Z: free in vanilla and in the mods it was tested with
		photoControlKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.photo_control", InputConstants.Type.KEYBOARD, InputConstants.KEY_Z, category));
		// F12: free in vanilla and in the mods it was tested with; it types nothing in the chat window
		chatShotKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.chat_shot", InputConstants.Type.KEYBOARD, InputConstants.KEY_F12, category));
		// C: next to the movement keys. Shares the key with vanilla toolbar saving (C + number) and F3 + C, which is fine:
		// in photo mode the game's own keys are off while the camera moves, and outside photo mode this key does nothing
		photoLockKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.shutterbug.photo_lock", InputConstants.Type.KEYBOARD, InputConstants.KEY_C, category));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (screenshotDelay > 0) {
				screenshotDelay--;
			} else if (screenshotDelay == 0) {
				screenshotDelay = -1;
				try {
					takeAdvancementScreenshot(client);
				} catch (Throwable t) {
					// a failed capture must never take the game down with it
					org.slf4j.LoggerFactory.getLogger("shutterbug").error("Advancement screenshot failed", t);
					ScreenshotActions.post(net.minecraft.network.chat.Component.literal(
							"Could not take the advancement screenshot: " + t.getMessage()).withStyle(net.minecraft.ChatFormatting.RED));
					pendingAdvancementName = null;
					isAdvancementScreenshot = false;
				}
			}

			// death screenshot, a moment after the death screen opened
			if (deathDelay > 0) {
				deathDelay--;
			} else if (deathDelay == 0) {
				deathDelay = -1;
				if (pendingDeathMessage != null && client.player != null) {
					BigCapture.takeDeath(client, pendingDeathMessage, config == null || config.deathShowScreen);
				}
				pendingDeathMessage = null;
			}

			// high-res screenshots and panoramas (rendered right here, between ticks and the next frame)
			while (highResKey.consumeClick()) {
				BigCapture.request(client, BigCapture.Kind.HIGH_RES);
			}
			while (panoramaKey.consumeClick()) {
				BigCapture.request(client, BigCapture.Kind.PANORAMA);
			}
			while (cleanKey.consumeClick()) {
				BigCapture.request(client, BigCapture.Kind.CLEAN);
			}
			BigCapture.tick(client);

			// photo mode: on/off, and off again when it can't go on (left the world, died, another camera mod)
			while (photoModeKey.consumeClick()) {
				PhotoMode.toggle(client);
			}
			while (photoControlKey.consumeClick()) {
				PhotoMode.toggleControl(client);
			}
			while (photoLockKey.consumeClick()) {
				PhotoMode.toggleLock(client);
			}
			PhotoMode.tick(client);
			while (chatShotKey.consumeClick()) {
				com.shutterbug.capture.ChatShot.keyInGame(client);
			}
			com.shutterbug.capture.ChatShot.tick(client);
			com.shutterbug.capture.TooltipShot.tick(client);
			EventShots.tick(client);

			// Gallery: the key only fires in-game (no screen open); title/pause screens are handled below.
			while (openGalleryKey.consumeClick()) {
				openGalleryRequested = true;
			}
			if (openGalleryRequested) {
				openGalleryRequested = false;
				GalleryScreen.open(client);
			}
			ScreenshotActions.tick();
			if (openSettingsRequested) {
				openSettingsRequested = false;
				SettingsScreen.open(client);
			}
			ThumbnailCache.tick(GalleryCompat.isGalleryScreen(GalleryCompat.currentScreen(client)));
		});

		// Let the gallery key also work on the title screen and the pause menu.
		ScreenEvents.BEFORE_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
			if (screen instanceof TitleScreen || screen instanceof PauseScreen) {
				ScreenKeyboardEvents.beforeKeyPress(screen).register((s, keyEvent) -> {
					if (openGalleryKey.matches(keyEvent)) {
						GalleryScreen.open(client);
					}
				});
			}
		});

		// Gallery icon buttons on the title screen and pause menu.
		MenuButtons.register();

		registerCommands();
	}

	private void registerCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			// "/shutterbug shot <id> <action>" is what the links in the "Screenshot saved" chat message run
			var shot = ClientCommands.argument("id", IntegerArgumentType.integer(1));
			for (String action : ScreenshotActions.ACTIONS) {
				shot.then(ClientCommands.literal(action)
						.executes((CommandContext<FabricClientCommandSource> context) -> {
							ScreenshotActions.runLink(IntegerArgumentType.getInteger(context, "id"), action);
							return 1;
						}));
			}

			dispatcher.register(ClientCommands.literal("shutterbug")
					.then(ClientCommands.literal("shot").then(shot))
					.then(ClientCommands.literal("config")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								openSettingsRequested = true;
								return 1;
							})
					)
					.executes((CommandContext<FabricClientCommandSource> context) -> {
						requestOpenGallery();
						return 1;
					})
					.then(ClientCommands.literal("gallery")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								requestOpenGallery();
								return 1;
							})
					)
					.then(ClientCommands.literal("delay")
							.then(ClientCommands.argument("ticks", IntegerArgumentType.integer(0))
									.executes((CommandContext<FabricClientCommandSource> context) -> {
										int ticks = IntegerArgumentType.getInteger(context, "ticks");
										config.advancementScreenshotDelayTicks = ticks;
										config.save();
										context.getSource().sendFeedback(Component.literal("§aAdvancement screenshot delay set to " + ticks + " ticks."));
										return 1;
									})
							)
					)
					.then(worldListCommand("whitelist", () -> config.whitelistedWorlds, "whitelist", "whitelisted", "Whitelisted Worlds"))
					.then(ClientCommands.literal("upload")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> UploadSettingsScreen.open(Minecraft.getInstance()));
								return 1;
							})
					)
					.then(ClientCommands.literal("imgur") // older name of the same page
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> UploadSettingsScreen.open(Minecraft.getInstance()));
								return 1;
							})
					)
					.then(ClientCommands.literal("highres")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								// after the chat screen has closed
								ScreenshotActions.runNextTick(() -> BigCapture.request(Minecraft.getInstance(), BigCapture.Kind.HIGH_RES));
								return 1;
							})
					)
					.then(ClientCommands.literal("photo")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> PhotoMode.toggle(Minecraft.getInstance()));
								return 1;
							})
					)
					.then(ClientCommands.literal("events")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> com.shutterbug.gallery.EventSettingsScreen.open(Minecraft.getInstance()));
								return 1;
							})
					)
					.then(ClientCommands.literal("deaths")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> DeathSettingsScreen.open(Minecraft.getInstance()));
								return 1;
							})
					)
					.then(ClientCommands.literal("clean")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> BigCapture.request(Minecraft.getInstance(), BigCapture.Kind.CLEAN));
								return 1;
							})
					)
					.then(ClientCommands.literal("panorama")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> BigCapture.request(Minecraft.getInstance(), BigCapture.Kind.PANORAMA));
								return 1;
							})
					)
					.then(ClientCommands.literal("capture")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> CaptureSettingsScreen.open(Minecraft.getInstance()));
								return 1;
							})
					)
					.then(ClientCommands.literal("folder")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> FolderSettingsScreen.open(Minecraft.getInstance()));
								return 1;
							})
					)
					.then(ClientCommands.literal("metadata")
							.executes((CommandContext<FabricClientCommandSource> context) -> {
								ScreenshotActions.runNextTick(() -> MetadataSettingsScreen.open(Minecraft.getInstance()));
								return 1;
							})
							.then(ClientCommands.literal("on")
									.executes((CommandContext<FabricClientCommandSource> context) -> {
										config.metadataEnabled = true;
										config.save();
										context.getSource().sendFeedback(Component.literal("§aScreenshot metadata turned on."));
										return 1;
									}))
							.then(ClientCommands.literal("off")
									.executes((CommandContext<FabricClientCommandSource> context) -> {
										config.metadataEnabled = false;
										config.save();
										context.getSource().sendFeedback(Component.literal("§cScreenshot metadata turned off."));
										return 1;
									}))
							.then(metadataFieldCommand())
							.then(metadataWorldCommand())
					)
			);
		});
	}

	/** "/shutterbug metadata field <name> on|off": the global switch for one piece of metadata. */
	private static LiteralArgumentBuilder<FabricClientCommandSource> metadataFieldCommand() {
		var node = ClientCommands.literal("field");
		for (MetadataField field : MetadataField.values()) {
			var fieldNode = ClientCommands.literal(field.name().toLowerCase(Locale.ROOT));
			for (boolean on : new boolean[]{true, false}) {
				fieldNode.then(ClientCommands.literal(on ? "on" : "off")
						.executes((CommandContext<FabricClientCommandSource> context) -> {
							if (on) config.metadataFields.remove(field.name());
							else config.metadataFields.put(field.name(), false);
							config.save();
							context.getSource().sendFeedback(Component.literal((on ? "§a" : "§c") + field.label
									+ " will " + (on ? "" : "not ") + "be saved in screenshots (global setting)."));
							return 1;
						}));
			}
			node.then(fieldNode);
		}
		return node;
	}

	/**
	 * "/shutterbug metadata world": opens the current world's metadata page;
	 * "... world on|off" forces metadata on/off here, "... world reset" goes back to the global settings.
	 */
	private static LiteralArgumentBuilder<FabricClientCommandSource> metadataWorldCommand() {
		var node = ClientCommands.literal("world")
				.executes((CommandContext<FabricClientCommandSource> context) -> {
					String world = getCurrentWorldName();
					if (world == null) {
						context.getSource().sendFeedback(Component.literal("§cYou must be in a world to use this command."));
						return 1;
					}
					ScreenshotActions.runNextTick(() -> {
						Minecraft mc = Minecraft.getInstance();
						config.worldMetadata(world);
						var current = GalleryCompat.currentScreen(mc);
						GalleryCompat.setScreen(mc, new MetadataSettingsScreen(
								current instanceof net.minecraft.client.gui.screens.ChatScreen ? null : current, world));
					});
					return 1;
				});
		for (String mode : new String[]{"on", "off", "reset"}) {
			node.then(ClientCommands.literal(mode)
					.executes((CommandContext<FabricClientCommandSource> context) -> {
						String world = getCurrentWorldName();
						if (world == null) {
							context.getSource().sendFeedback(Component.literal("§cYou must be in a world to use this command."));
							return 1;
						}
						if (mode.equals("reset")) {
							config.metadataWorlds.remove(world);
							context.getSource().sendFeedback(Component.literal("§a'§f" + world + "§a' uses the global metadata settings again."));
						} else {
							config.worldMetadata(world).enabled = mode.equals("on");
							context.getSource().sendFeedback(Component.literal("§aMetadata is now always " + mode + " in '§f" + world + "§a'."));
						}
						config.save();
						return 1;
					}));
		}
		return node;
	}

	/**
	 * "add" (current world), "remove [name]", "list" and "clear" for one of the world/server name lists.
	 * The list is looked up on every use because the config object can be replaced.
	 */
	private static LiteralArgumentBuilder<FabricClientCommandSource> worldListCommand(
			String literal, Supplier<List<String>> list, String noun, String adjective, String title) {
		String cap = Character.toUpperCase(noun.charAt(0)) + noun.substring(1);
		return ClientCommands.literal(literal)
				.then(ClientCommands.literal("add")
						.executes((CommandContext<FabricClientCommandSource> context) -> {
							String world = getCurrentWorldName();
							if (world == null) {
								context.getSource().sendFeedback(Component.literal("§cYou must be in a world to use this command."));
							} else if (list.get().contains(world)) {
								context.getSource().sendFeedback(Component.literal("§c'§f" + world + "§c' is already " + adjective + "."));
							} else {
								list.get().add(world);
								config.save();
								context.getSource().sendFeedback(Component.literal("§aAdded '§f" + world + "§a' to " + noun + "."));
							}
							return 1;
						})
				)
				.then(ClientCommands.literal("remove")
						.executes((CommandContext<FabricClientCommandSource> context) -> {
							String world = getCurrentWorldName();
							if (world == null) {
								context.getSource().sendFeedback(Component.literal("§cYou must be in a world, or specify a name, to use this command."));
							} else {
								removeFromList(context, list.get(), world, noun);
							}
							return 1;
						})
						.then(ClientCommands.argument("name", StringArgumentType.greedyString())
								.suggests((context, builder) -> {
									String prefix = builder.getRemaining().toLowerCase();
									for (String worldName : list.get()) {
										if (worldName.toLowerCase().startsWith(prefix)) {
											builder.suggest(worldName);
										}
									}
									return builder.buildFuture();
								})
								.executes((CommandContext<FabricClientCommandSource> context) -> {
									removeFromList(context, list.get(), StringArgumentType.getString(context, "name"), noun);
									return 1;
								})
						)
				)
				.then(ClientCommands.literal("list")
						.executes((CommandContext<FabricClientCommandSource> context) -> {
							String joined = String.join("\n- ", list.get());
							context.getSource().sendFeedback(Component.literal("§b" + title + ":\n- " + (joined.isEmpty() ? "None" : joined)));
							return 1;
						})
				)
				.then(ClientCommands.literal("clear")
						.executes((CommandContext<FabricClientCommandSource> context) -> {
							list.get().clear();
							config.save();
							context.getSource().sendFeedback(Component.literal("§c" + cap + " cleared."));
							return 1;
						})
				);
	}

	private static void removeFromList(CommandContext<FabricClientCommandSource> context, List<String> list, String name, String noun) {
		if (list.remove(name)) {
			config.save();
			context.getSource().sendFeedback(Component.literal("§aRemoved '§f" + name + "§a' from " + noun + "."));
		} else {
			context.getSource().sendFeedback(Component.literal("§c'§f" + name + "§c' is not in the " + noun + "."));
		}
	}

	private void takeAdvancementScreenshot(Minecraft client) {
		if (client.gameRenderer.mainRenderTarget() == null) return;
		isAdvancementScreenshot = true;

		// We use the standard 3-argument grab.
		// Our new ScreenshotMixin will seamlessly intercept this and apply the custom name and folder!
		Screenshot.grab(
				client.gameDirectory,
				client.gameRenderer.mainRenderTarget(),
				(message) -> client.execute(() -> client.gui.hud.getChat().addClientSystemMessage(message))
		);
	}

	/** The death screen just opened: schedules a death screenshot if this world and this kind of death want one. */
	public static void onDeath(Component causeOfDeath) {
		Minecraft mc = Minecraft.getInstance();
		String world = getCurrentWorldName();
		if (config == null || world == null || !config.deathWorlds.contains(world) || deathDelay >= 0) return;
		DeathType type = DeathType.classify(causeOfDeath, mc);
		if (config.deathTypesOffIn(world).contains(type.name())) return;
		pendingDeathMessage = causeOfDeath.getString();
		deathDelay = config.deathDelayTicks;
	}

	/**
	 * The rule for names that go into file names (advancement screenshots, panoramas): lower case letters and
	 * digits only, spaces become "_", everything else is left out. "Diamonds!" gives "diamonds",
	 * "My World #2" gives "my_world_2". Can be empty.
	 */
	public static String fileNamePart(String name) {
		if (name == null) return "";
		return name.toLowerCase(java.util.Locale.ROOT)
				.replaceAll("[^a-z0-9\\s]", "")
				.trim()
				.replaceAll("\\s+", "_");
	}

	public static String getCurrentWorldName() {
		Minecraft client = Minecraft.getInstance();
		if (client == null) return null;

		if (client.getCurrentServer() != null) {
			return cleanName(client.getCurrentServer().name);
		} else if (client.getSingleplayerServer() != null) {
			return cleanName(client.getSingleplayerServer().getWorldData().getLevelName());
		}
		return null;
	}

	public static String cleanName(String name) {
		if (name == null) return null;
		return name.replaceAll("[\\\\/:*?\"<>|]", "_");
	}
}