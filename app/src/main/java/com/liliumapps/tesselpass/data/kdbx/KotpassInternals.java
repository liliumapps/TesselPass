package com.liliumapps.tesselpass.data.kdbx;

import app.keemobile.kotpass.cryptography.format.BaseCiphers;
import app.keemobile.kotpass.cryptography.format.KdfProvider;
import app.keemobile.kotpass.database.EncoderKt;
import app.keemobile.kotpass.database.KeePassDatabase;
import app.keemobile.kotpass.xml.DefaultXmlContentParser;
import app.keemobile.kotpass.xml.XmlContentParser;

import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

/**
 * kotpass ships its Argon2 / AES-KDF implementation as a Kotlin {@code internal} object, which
 * Kotlin callers cannot name but which is a public class in bytecode. Java can reach it, so
 * {@link KdbxKdf} wraps it with parameter limits instead of reimplementing the KDFs.
 *
 * <p>kotpass 0.13.0's public {@code encode} is {@code regenerateVectors} (fresh master seed, IV,
 * KDF seed and inner stream key) followed by its private {@code encodeAsBinary}. A vault protected
 * by a YubiKey must keep its KDF seed between saves (see {@link Kdbx#encode}), so
 * {@link #encodeAsIs} calls {@code encodeAsBinary} directly on a database whose other vectors the
 * caller has already regenerated. The method is reached by reflection under its original name
 * (kept by proguard-rules.pro); KdbxChallengeTest fails if kotpass changes it.
 */
final class KotpassInternals {
    static final KdfProvider BASE_KDF =
        app.keemobile.kotpass.cryptography.format.BaseKdfProvider.INSTANCE;

    private static volatile Method encodeAsBinary;

    private KotpassInternals() {
    }

    /** Writes {@code database} exactly as given, without regenerating any seed. */
    static void encodeAsIs(KeePassDatabase database, OutputStream output, KdfProvider kdfProvider) throws Exception {
        try {
            encodeMethod().invoke(null, database, output, DefaultXmlContentParser.INSTANCE, BaseCiphers.getEntries(), kdfProvider);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw e;
        }
    }

    private static Method encodeMethod() throws NoSuchMethodException {
        Method method = encodeAsBinary;
        if (method == null) {
            method = EncoderKt.class.getDeclaredMethod(
                "encodeAsBinary",
                KeePassDatabase.class,
                OutputStream.class,
                XmlContentParser.class,
                List.class,
                KdfProvider.class
            );
            method.setAccessible(true);
            encodeAsBinary = method;
        }
        return method;
    }
}
