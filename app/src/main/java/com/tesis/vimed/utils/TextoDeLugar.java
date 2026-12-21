package com.tesis.vimed.utils;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Las reglas para decidir qué pedazo de una dirección sirve como nombre de
 * un lugar y cuál es ruido.
 *
 * Están acá y no adentro de la pantalla del mapa por un solo motivo: son
 * Java puro, sin nada de Android, así que se pueden probar. El caso que las
 * trajo —"HGRR+GV4, Capiatá, 110235 Paraguay" apareciendo como lugar de una
 * cita— es de los que no se notan hasta que alguien lee el recordatorio.
 */
public final class TextoDeLugar {

    /**
     * El alfabeto de los Plus Code: veinte caracteres, sin vocales, elegidos
     * a propósito para que un código no forme una palabra.
     */
    private static final String ALFABETO = "23456789CFGHJMPQRVWXcfghjmpqrvwx";

    private static final String PLUS_CODE =
        "[" + ALFABETO + "]{2,8}\\+[" + ALFABETO + "]{0,7}";

    private TextoDeLugar() {}

    /**
     * Un Plus Code de Google: "HGRR+GV4", o el largo "6PH8HGRR+GV4".
     *
     * Es lo que contesta el Geocoder cuando no tiene una dirección que dar,
     * cosa común donde las calles no están nombradas. Como dato de ubicación
     * es correcto; como nombre de un consultorio, no le dice nada a nadie.
     */
    public static boolean esPlusCode(String s) {
        if (s == null) return false;
        return s.trim().replace(",", "").matches(PLUS_CODE);
    }

    /** Saca de un texto las palabras que sean Plus Code ("HGRR+GV4 Capiatá"). */
    public static String sinPlusCode(String parte) {
        if (parte == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String palabra : parte.trim().split("\\s+")) {
            if (esPlusCode(palabra)) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(palabra);
        }
        return sb.toString().trim();
    }

    /**
     * ¿Sirve como nombre del lugar?
     * Un Plus Code no, y un número suelto tampoco: eso es la altura de la
     * calle, que ya viene en la dirección.
     */
    public static boolean esNombre(String s) {
        if (s == null) return false;
        String t = s.trim();
        return !t.isEmpty() && !esPlusCode(t) && !t.matches("\\d+[a-zA-Z]?");
    }

    /**
     * El mismo texto en minúsculas y sin tildes, solo para comparar.
     * Hace falta para no terminar con "capiata, Capiatá, Paraguay" cuando
     * alguien busca sin acentos, que es como escribe la mayoría.
     */
    public static String plano(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT);
    }
}
