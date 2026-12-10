package org.schabi.newpipe.player.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.util.Log;

import android.content.Context;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.Consumer;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Framework-only runner: no test libraries can shadow dependencies of the release APK. */
public final class GoldCaptionRuntimeTest extends Instrumentation {
    @Override
    public void onCreate(final Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        final Bundle result = new Bundle();
        try {
            missingTranslatorDoesNotCrashAndPreservesEnglish();
            signedAppDownloadsModelAndTranslatesRealCue();
            result.putString("stream", "\nPASS: English fallback preserved.\n"
                    + "PASS: German cue rendered after ML Kit download.\nOK (2 tests)\n");
            finish(Activity.RESULT_OK, result);
        } catch (final Throwable failure) {
            Log.e("GoldCaptions", "Signed caption instrumentation failed", failure);
            result.putString("stream", "\nCaption instrumentation failed: " + failure + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void assertTrue(final String message, final boolean value) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private Class<?> targetClass(final String name) throws ReflectiveOperationException {
        return Class.forName(name, true, getTargetContext().getClassLoader());
    }

    private static Object invoke(final Object receiver, final String name, final Object... args) {
        try {
            for (final Method method : receiver.getClass().getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                    method.setAccessible(true);
                    return method.invoke(receiver, args);
                }
            }
            throw new NoSuchMethodException(name);
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException(name, failure);
        }
    }

    private Object cue() {
        try {
            return invoke(invoke(targetClass("com.google.android.exoplayer2.text.Cue$Builder")
                    .getDeclaredConstructor().newInstance(), "setText", "Good morning."), "build");
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException("Release caption cue", failure);
        }
    }

    private static String textOf(final Object cues) {
        final List<?> list = (List<?>) cues;
        if (list.isEmpty()) {
            return "";
        }
        try {
            final Object cue = list.get(0);
            final Object text = cue.getClass().getField("text").get(cue);
            return text == null ? "" : text.toString();
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException("Reading the actual rendered cue", failure);
        }
    }

    private Object controller(final boolean missing, final Consumer<String> show,
                              final Runnable ready, final Runnable error) {
        try {
            final Class<?> implementation = targetClass(
                    "org.schabi.newpipe.player.ui.GoldCaptionTranslator");
            for (final Constructor<?> ctor : implementation.getDeclaredConstructors()) {
                final Class<?>[] params = ctor.getParameterTypes();
                if (params.length != 4 || (params[0] == Context.class) == missing) {
                    continue;
                }
                final Object renderer = Proxy.newProxyInstance(params[1].getClassLoader(),
                        new Class<?>[] {params[1]}, (proxy, method, args) -> {
                            show.accept(textOf(args[0]));
                            return null;
                        });
                final Object provider = missing
                        ? Proxy.newProxyInstance(params[0].getClassLoader(),
                                new Class<?>[] {params[0]}, (proxy, method, args) -> null)
                        : getTargetContext();
                ctor.setAccessible(true);
                return ctor.newInstance(provider, renderer, ready, error);
            }
            throw new NoSuchMethodException("Caption controller constructor");
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException("Calling the release caption controller", failure);
        }
    }

    private void missingTranslatorDoesNotCrashAndPreservesEnglish() {
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> rendered = new AtomicReference<>();
        runOnMainSync(() -> {
            final Object tested = controller(true, rendered::set,
                    () -> { throw new AssertionError("Unexpected success"); },
                    () -> failed.set(true));
            invoke(tested, "render", Collections.singletonList(cue()));
            invoke(tested, "prepare");
            invoke(tested, "close");
        });
        assertTrue("Missing backend did not report failure", failed.get());
        assertTrue("English cue was not preserved", "Good morning.".equals(rendered.get()));
    }

    private void signedAppDownloadsModelAndTranslatesRealCue() throws InterruptedException {
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicBoolean failed = new AtomicBoolean();
        final AtomicReference<String> translated = new AtomicReference<>();
        final AtomicReference<Object> holder = new AtomicReference<>();
        runOnMainSync(() -> {
            final Object tested = controller(false, text -> {
                if (text.toLowerCase(Locale.ROOT).contains("morgen")) {
                    translated.set(text);
                    finished.countDown();
                }
            }, () -> invoke(holder.get(), "render", Collections.singletonList(cue())), () -> {
                failed.set(true);
                finished.countDown();
            });
            holder.set(tested);
            invoke(tested, "prepare");
        });
        try {
            assertTrue("ML Kit model download/translation timed out", finished.await(150,
                    TimeUnit.SECONDS));
            assertTrue("ML Kit translator reported a model/startup failure", !failed.get());
            assertTrue("No rendered German cue", translated.get() != null);
        } finally {
            runOnMainSync(() -> invoke(holder.get(), "close"));
        }
    }
}
