# 🌲 StreamCraft

**Break the Game, Not the Community.**

StreamCraft is a Minecraft mod that connects your Twitch stream with your Minecraft gameplay. It allows viewers to redeem Twitch Channel Points and trigger in-game effects, creating fun, unpredictable and chaotic moments during your streams.

Whether you're trying to survive, build or explore, your viewers can make things a little more interesting!

## ✨ Features

- 🎮 **Minecraft Integration** – Connect Twitch interactions with your Minecraft gameplay.
- 💜 **Twitch Channel Points** – Let viewers redeem rewards using Twitch Channel Points.
- 💥 **Gameplay Effects** – Trigger effects that can disrupt your gameplay.
- 🎥 **Streamer Interaction** – Give viewers a way to participate directly in your streams.
- 🌲 **Community Driven** – Designed to make streaming more interactive and entertaining.

Features may vary depending on the current release.

## 📥 Installation

1. Download the latest StreamCraft release from the [Releases](https://github.com/NipterPhoenixReal/StreamCraft/releases) page.
2. Make sure you have the required Minecraft version and mod loader.
3. Download any required dependencies listed with the release.
4. Place the StreamCraft `.jar` file into your Minecraft `mods` folder.
5. Launch Minecraft using the correct mod loader.
6. Follow the setup instructions to connect Twitch.

**Important:** Check the release notes for version compatibility and additional installation requirements.

## 🔧 Configuration

You need a Twitch Affiliate or Partner account. After installing StreamCraft:

1. Create an app at <https://dev.twitch.tv/console/apps> and set its client type to **Public**.
2. Launch Minecraft and open a world.
3. In game chat, type `twitch YOUR_CLIENT_ID`.
4. Hide your stream, then click the login link shown in chat.
5. Configure your Channel Point rewards in `config/twitchpoints/reward-list-v2.json`, then type `twitch reload`.
6. Test your rewards before going live.

| Command | What it does |
| --- | --- |
| `twitch login` | Shows the login link again |
| `twitch reload` | Re-reads the reward list and updates Twitch |
| `twitch pause` / `twitch resume` | Pauses or resumes all rewards |

**Warning:** the default "Alt F4" reward (100,000 points) closes your game. Never share `config/twitchpoints/login-token.txt`, which gives access to your channel's rewards.

For more detailed instructions, visit the Setup Guide in our [Discord server](https://discord.gg/8g4YV7ZkW2).

## 🐛 Reporting Bugs

Found a bug or experiencing an issue? Please report it through [GitHub Issues](https://github.com/NipterPhoenixReal/StreamCraft/issues).

When submitting a bug report, include:

- Minecraft version
- StreamCraft version
- Mod loader and version
- A description of the issue
- Steps to reproduce the issue
- Relevant crash logs or screenshots

Please check existing issues before submitting a new report.

## 💡 Suggestions & Feedback

Have an idea for a new feature or gameplay effect? We welcome suggestions and feedback from the community!

You can share your ideas through [GitHub Issues](https://github.com/NipterPhoenixReal/StreamCraft/issues) or our Discord server.

## 🧪 Beta Testing

Want to help test upcoming features? Join our Discord community and look for the beta-testing channel.

Beta versions may contain bugs, unfinished features or unexpected behaviour.

## 💬 Community & Support

Need help, want to share your gameplay or meet other StreamCraft users? Join our Discord community!

- 💬 Discord: [Join the Community](https://discord.gg/8g4YV7ZkW2)
- 🐙 GitHub: [View Repository](https://github.com/NipterPhoenixReal/StreamCraft)
- 📥 Downloads: [Latest Releases](https://github.com/NipterPhoenixReal/StreamCraft/releases)
- 🐛 Bug Reports: [GitHub Issues](https://github.com/NipterPhoenixReal/StreamCraft/issues)

## 👨‍💻 Development

StreamCraft is developed with the goal of making Minecraft streams more interactive and entertaining.

The source code is available in this repository. To build it, run `./gradlew build` with Java 25. The jar is written to `build/libs/`.

Contributions, suggestions and bug reports are welcome, subject to the project's contribution guidelines.

## 📜 License

The licensing terms for StreamCraft will be provided in the repository's `LICENSE` file.

Please check the license before redistributing or modifying the project.
