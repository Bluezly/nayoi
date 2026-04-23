# nayoi

nayoi is a small tool I made to build Minecraft plugins without using
Gradle or Maven.

Sometimes those tools feel too heavy just to build a simple plugin, so
this tool keeps things simple. It's just one Java file that handles
building your plugin.

------------------------------------------------------------------------

## What it can do

-   create new plugin projects
-   download Paper / Spigot / Folia API automatically
-   download Maven dependencies
-   compile Java or Kotlin
-   generate `plugin.yml`
-   build the final `.jar`
-   watch files and rebuild automatically
-   run a server in dev mode

------------------------------------------------------------------------

## Requirements

-   Java 17 or newer
-   `javac` available in your terminal
-   internet connection

------------------------------------------------------------------------

## Download

``` bash
git clone https://github.com/Bluezly/nayoi.git
cd nayoi
```

------------------------------------------------------------------------

## Compile

``` bash
javac nayoi.java
java nayoi
```

------------------------------------------------------------------------

## Create a plugin

``` bash
java nayoi --init
```

or

``` bash
java nayoi new MyPlugin
```

------------------------------------------------------------------------

## Build

``` bash
java ../nayoi
```

Output:

    build/

------------------------------------------------------------------------

## Watch

``` bash
java nayoi --watch
```

------------------------------------------------------------------------

## Dev

``` bash
java nayoi --dev
```

------------------------------------------------------------------------

## Dependencies

``` bash
java nayoi add gson
java nayoi add com.google.code.gson:gson:2.10.1
```

------------------------------------------------------------------------

## Idea

build Minecraft plugins without heavy build tools.
