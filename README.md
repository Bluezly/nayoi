# nayoi

nayoi is a small tool I made to build Minecraft plugins without using Gradle or Maven.

Sometimes those tools feel too heavy just to build a simple plugin, so this tool keeps things simple.  
It's just one Java file that handles building your plugin.

---

## What it can do

- create new plugin projects
- download Paper / Spigot / Folia API automatically
- download Maven dependencies
- compile Java or Kotlin
- generate `plugin.yml`
- build the final `.jar`
- watch files and rebuild automatically
- run a server in dev mode

---

## Requirements

You only need:

- Java 17 or newer
- `javac` available in your terminal
- internet connection (for downloading APIs)

---

## Download

Clone the repository:


git clone https://github.com/Bluezly/nayoi.git

cd nayoi


Or just download the `nayoi.java` file.

---

## Compile

Compile the tool:


javac nayoi.java


Then run it with:


java nayoi


---

## Create a plugin

To create a new plugin project:


java nayoi --init


Or quick project creation:


java nayoi new MyPlugin


---

## Build your plugin

Inside the project folder run:


java ../nayoi


The plugin jar will be created inside:


build/


---

## Watch mode

Automatically rebuild when files change:


java nayoi --watch


---

## Dev mode

Build, run the server, and auto reload the plugin:


java nayoi --dev


---

## Add dependencies

Example:


java nayoi add gson


or full Maven format:


java nayoi add com.google.code.gson:gson:2.10.1


---

## Idea

The idea behind nayoi is simple:

build Minecraft plugins without heavy build tools.
