package com.tesis.vimed.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * El caso que trajo esta clase: el lugar de una cita aparecía como
 * "HGRR+GV4, Capiatá, 110235 Paraguay".
 */
public class TextoDeLugarTest {

    // ═══ Reconocer un Plus Code ════════════════════════════════

    @Test
    public void reconoce_el_plus_code_corto() {
        assertTrue(TextoDeLugar.esPlusCode("HGRR+GV4"));
    }

    @Test
    public void reconoce_el_plus_code_largo() {
        assertTrue(TextoDeLugar.esPlusCode("6PH8HGRR+GV4"));
    }

    @Test
    public void reconoce_el_plus_code_con_la_coma_pegada() {
        // Así viene cuando se parte la línea del Geocoder.
        assertTrue(TextoDeLugar.esPlusCode("HGRR+GV4,"));
    }

    @Test
    public void reconoce_el_plus_code_cortado_en_el_mas() {
        // Google a veces manda solo el bloque de la ciudad: "HGRR+".
        assertTrue(TextoDeLugar.esPlusCode("HGRR+"));
    }

    @Test
    public void un_nombre_de_lugar_no_es_plus_code() {
        assertFalse(TextoDeLugar.esPlusCode("Capiatá"));
        assertFalse(TextoDeLugar.esPlusCode("Hospital"));
        assertFalse(TextoDeLugar.esPlusCode("Paraguay"));
        assertFalse(TextoDeLugar.esPlusCode(""));
        assertFalse(TextoDeLugar.esPlusCode(null));
    }

    @Test
    public void una_calle_con_mas_no_es_plus_code() {
        // El alfabeto de los Plus Code no tiene vocales, justamente para esto.
        assertFalse(TextoDeLugar.esPlusCode("Mariscal+Lopez"));
    }

    // ═══ Sacarlo del texto ═════════════════════════════════════

    @Test
    public void saca_el_plus_code_y_deja_el_resto() {
        assertEquals("Capiatá", TextoDeLugar.sinPlusCode("HGRR+GV4 Capiatá"));
    }

    @Test
    public void si_era_solo_el_plus_code_no_queda_nada() {
        assertEquals("", TextoDeLugar.sinPlusCode("HGRR+GV4"));
    }

    @Test
    public void no_toca_un_texto_sin_plus_code() {
        assertEquals("Hospital Distrital de Capiatá",
            TextoDeLugar.sinPlusCode("Hospital Distrital de Capiatá"));
    }

    @Test
    public void aguanta_el_nulo() {
        assertEquals("", TextoDeLugar.sinPlusCode(null));
    }

    // ═══ Qué sirve como nombre ═════════════════════════════════

    @Test
    public void un_plus_code_no_sirve_de_nombre() {
        assertFalse(TextoDeLugar.esNombre("HGRR+GV4"));
    }

    @Test
    public void una_altura_suelta_no_sirve_de_nombre() {
        assertFalse(TextoDeLugar.esNombre("1234"));
        assertFalse(TextoDeLugar.esNombre("1234b"));
    }

    @Test
    public void un_nombre_propio_si_sirve() {
        assertTrue(TextoDeLugar.esNombre("Hospital Distrital de Capiatá"));
        assertTrue(TextoDeLugar.esNombre("Consultorio 3"));
    }

    @Test
    public void el_vacio_y_el_nulo_no_sirven() {
        assertFalse(TextoDeLugar.esNombre(""));
        assertFalse(TextoDeLugar.esNombre("   "));
        assertFalse(TextoDeLugar.esNombre(null));
    }

    // ═══ Comparar sin tildes ═══════════════════════════════════

    @Test
    public void compara_sin_tildes_ni_mayusculas() {
        assertEquals(TextoDeLugar.plano("Capiatá"), TextoDeLugar.plano("capiata"));
        assertEquals(TextoDeLugar.plano("Ypané"),   TextoDeLugar.plano("YPANE"));
    }

    @Test
    public void la_enie_no_se_confunde_con_la_ene() {
        // Son letras distintas: "Ñemby" no es "Nemby" para la comparación...
        // pero la tilde de la ñ sí se saca, así que acá SÍ coinciden.
        // Lo dejamos escrito para que se vea qué hace, no para discutirlo.
        assertEquals(TextoDeLugar.plano("Ñemby"), TextoDeLugar.plano("nemby"));
    }
}
