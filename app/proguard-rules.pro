-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class org.jaudiotagger.** { *; }
-keep class ai.onnxruntime.** { *; }
-keep class btm.m.auraplayer.rear.RearScreenShellService { *; }
-keep class btm.m.auraplayer.audio.usb.UsbAudioStream { *; }

# Desktop AWT/ImageIO/Swing references inside jaudiotagger unused on Android
-dontwarn java.awt.Graphics2D
-dontwarn java.awt.Image
-dontwarn java.awt.geom.AffineTransform
-dontwarn java.awt.image.BufferedImage
-dontwarn java.awt.image.ImageObserver
-dontwarn java.awt.image.RenderedImage
-dontwarn javax.imageio.ImageIO
-dontwarn javax.imageio.ImageWriter
-dontwarn javax.imageio.stream.ImageInputStream
-dontwarn javax.imageio.stream.ImageOutputStream
-dontwarn javax.swing.filechooser.FileFilter
-dontwarn sun.security.action.GetPropertyAction

# mochi-compose 0.3.0 was compiled against material-color-utilities 4.x, where
# DynamicScheme lived in com.materialkolor.scheme. This project uses 6.x, where it
# moved to com.materialkolor.dynamiccolor. Only mochi's unused ThemeController
# default path (generateColorScheme/lightColorScheme) references the old location.
-dontwarn com.materialkolor.scheme.DynamicScheme
-dontwarn com.materialkolor.scheme.DynamicScheme$Platform
-dontwarn com.materialkolor.scheme.DynamicScheme$Companion
