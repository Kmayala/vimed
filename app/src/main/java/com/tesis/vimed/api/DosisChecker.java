package com.tesis.vimed.api;

import com.tesis.vimed.models.CatalogoMedicamento;
import com.tesis.vimed.models.PerfilClinico;

import java.util.List;
import java.util.Locale;

/**
 * Compara la dosis que cargó la persona contra la del catálogo.
 *
 * QUÉ PUEDE Y QUÉ NO PUEDE DECIR ESTO. El catálogo guarda una sola
 * `dosis_comun` por medicamento: la presentación habitual, no un rango
 * terapéutico con mínimo y máximo. Por eso este chequeo NUNCA afirma que
 * una dosis sea incorrecta o peligrosa — no tiene con qué. Lo único que
 * puede decir, y lo que dice, es "esto no se parece a lo habitual,
 * revisalo contra la receta".
 *
 * Esa distinción no es un tecnicismo: una dosis alta puede estar
 * perfectamente indicada por el médico, y presentarla como un error haría
 * que la persona desconfíe de su tratamiento o, peor, que se acostumbre a
 * saltear avisos y después ignore uno que sí importaba.
 *
 * Lo que sí atrapa bien son los errores de tipeo, que son el riesgo real
 * al cargar a mano: el cero de más (50 mg → 500 mg) y la unidad
 * equivocada (5 ml de jarabe cargados como 5 mg).
 *
 * Clase PURA: sin red ni Android, se prueba con datos de laboratorio.
 */
public final class DosisChecker {

    /** A partir de esta proporción respecto de lo habitual, se avisa. */
    static final float FACTOR_REVISAR = 2f;

    /** A partir de acá el aviso es fuerte: huele a cero de más o de menos. */
    static final float FACTOR_ALTO = 5f;

    private DosisChecker() {}

    public enum Nivel {
        /** No hay nada que decir, o no hay con qué comparar. */
        NINGUNO,
        /** Difiere de lo habitual: vale la pena mirarlo. */
        REVISAR,
        /** Difiere muchísimo: casi seguro es un error de tipeo. */
        ALTO
    }

    public static class Aviso {
        public final Nivel nivel;
        public final String texto;
        /** Dosis habitual del catálogo, para mostrarla en el mensaje. */
        public final String dosisHabitual;

        /**
         * True si este aviso salió de mirar el total diario (el peso, la
         * edad o el techo del medicamento) y no la dosis de una toma.
         *
         * Lo necesita la pantalla de carga: el aviso común ya se mostró en
         * el paso de la dosis, pero el del peso recién se puede calcular al
         * final —cuando ya se eligió la frecuencia—, así que es la primera
         * vez que la persona lo ve y hay que mostrarlo aunque no sea ALTO.
         */
        public final boolean usaPerfil;

        Aviso(Nivel nivel, String texto, String dosisHabitual) {
            this(nivel, texto, dosisHabitual, false);
        }

        Aviso(Nivel nivel, String texto, String dosisHabitual, boolean usaPerfil) {
            this.nivel = nivel;
            this.texto = texto;
            this.dosisHabitual = dosisHabitual;
            this.usaPerfil = usaPerfil;
        }

        public boolean hayAlgoQueDecir() { return nivel != Nivel.NINGUNO; }
    }

    private static final Aviso SIN_AVISO = new Aviso(Nivel.NINGUNO, null, null);

    /** Busca el medicamento en el catálogo y revisa la dosis contra él. */
    public static Aviso revisar(String nombreTipeado, List<CatalogoMedicamento> catalogo,
                                float dosis, String unidad) {
        return revisar(CatalogoMatcher.buscar(nombreTipeado, catalogo), dosis, unidad);
    }

    /**
     * Igual que {@link #revisar(CatalogoMedicamento, float, String)} pero
     * teniendo en cuenta el peso y la edad del paciente.
     *
     * QUÉ AGREGA EL PESO, Y QUÉ NO. Cuando la entrada del catálogo tiene
     * cargado el rango en mg por kilo y por día, se puede calcular cuánto le
     * correspondería a ESTA persona y comparar contra lo que cargó. Eso es
     * bastante más específico que la comparación contra la presentación
     * habitual, pero sigue siendo lo mismo en el fondo: una comparación
     * contra una referencia, no una indicación. La app no receta.
     *
     * Cuando el catálogo NO tiene esos números —que hoy es el caso de casi
     * todo el catálogo— este método se comporta exactamente igual que el de
     * siempre. Es a propósito: sin fuente clínica no hay nada que calcular,
     * y una cuenta inventada sobre un dato médico es peor que no decir nada.
     *
     * @param perfil      peso y edad; puede venir vacío.
     * @param tomasPorDia cuántas veces al día se toma. Con 0 o menos no se
     *                    revisa la dosis diaria: sin saber la frecuencia,
     *                    50 mg pueden ser 50 o 200 por día.
     */
    public static Aviso revisar(CatalogoMedicamento referencia, float dosis,
                                String unidad, PerfilClinico perfil, int tomasPorDia) {
        return revisar(referencia, dosis, unidad, perfil, tomasPorDia, false);
    }

    /**
     * @param paraOtraPersona true cuando quien está cargando el medicamento
     *        es el cuidador y no quien lo toma. Cambia a tercera persona lo
     *        que habla del paciente —"su médico", "estaría tomando"—, pero
     *        NO lo que habla de quien carga: "cargaste 500 mg" sigue siendo
     *        correcto, porque la que cargó es ella.
     */
    public static Aviso revisar(CatalogoMedicamento referencia, float dosis,
                                String unidad, PerfilClinico perfil,
                                int tomasPorDia, boolean paraOtraPersona) {
        // El chequeo de siempre manda: un cero de más o una unidad
        // equivocada son errores más graves y más frecuentes que una dosis
        // diaria fuera de rango, y hay que mostrar UN aviso, no dos.
        Aviso base = revisar(referencia, dosis, unidad, paraOtraPersona);
        if (base.hayAlgoQueDecir()) return base;

        // perfil puede venir null y aun así hay algo que revisar: el techo
        // diario no depende del peso ni de la edad.
        if (referencia == null || dosis <= 0) return SIN_AVISO;

        Aviso porPeso = revisarDosisDiaria(referencia, dosis, unidad, perfil,
            tomasPorDia, paraOtraPersona);
        if (porPeso.hayAlgoQueDecir()) return porPeso;

        return revisarEdad(referencia, perfil, paraOtraPersona);
    }

    /** "su médico" cuando la carga el cuidador, "tu médico" cuando es propia. */
    private static String suMedico(boolean paraOtraPersona) {
        return paraOtraPersona ? "su médico" : "tu médico";
    }

    /**
     * Compara la dosis diaria contra el rango por kilo del catálogo.
     * Devuelve SIN_AVISO si falta cualquiera de los datos que necesita.
     */
    private static Aviso revisarDosisDiaria(CatalogoMedicamento ref, float dosis,
                                            String unidad, PerfilClinico perfil,
                                            int tomasPorDia, boolean paraOtraPersona) {
        if (tomasPorDia <= 0) return SIN_AVISO;

        // Sin rango por kilo todavía se puede hacer algo, y para este
        // catálogo es lo único que se puede hacer: comparar el total
        // diario contra el techo máximo del medicamento. Ver el comentario
        // largo en revisarTechoDiario sobre por qué el mg/kg no aplica acá.
        if (!ref.tieneReferenciaPorPeso()) {
            return revisarTechoDiario(ref, dosis, unidad, tomasPorDia, paraOtraPersona);
        }
        if (perfil == null || !perfil.tienePeso()) {
            return revisarTechoDiario(ref, dosis, unidad, tomasPorDia, paraOtraPersona);
        }

        // El rango del catálogo está en mg/kg. Comparar contra ml o UI no
        // significaría nada.
        if (!mismaUnidad(unidad, "mg") || !mismaUnidad(ref.getUnidad(), "mg")) {
            return SIN_AVISO;
        }

        float peso = perfil.getPesoKg();
        float diariaCargada = dosis * tomasPorDia;

        float min = ref.getDosisMgKgDiaMin() * peso;
        float max = ref.getDosisMgKgDiaMax() * peso;

        // El techo absoluto recorta el MÁXIMO: muchos medicamentos se
        // dosifican por kilo HASTA un tope, y sin esto una persona de 110 kg
        // recibiría una referencia por encima de la dosis máxima real.
        //
        // El mínimo NO se recorta. Estar por debajo del techo no es estar
        // por debajo de la dosis mínima que hace efecto: son dos cosas
        // distintas. Recortando los dos, en una persona pesada el rango
        // colapsaba —min y max quedaban los dos en el tope— y cualquier
        // dosis por debajo del máximo salía avisada como "estás tomando
        // menos de lo habitual". Justo a quien más chances tiene de estar
        // bien medicado.
        float tope = ref.getDosisMaxDia();
        if (tope > 0 && max > tope) max = tope;

        // Si el tope deja el máximo por debajo del mínimo por peso, el
        // rango es incoherente y no hay nada sensato que decir. Callarse es
        // mejor que mostrar "de 4400 a 4000 mg por día".
        if (min > max) return SIN_AVISO;

        String nombre = ref.getNombreComercial() != null
            ? ref.getNombreComercial() : "este medicamento";
        String rango = formatear(min) + " a " + formatear(max) + " mg por día";
        String cargado = "Con " + formatear(dosis) + " mg " + vecesAlDia(tomasPorDia)
            + (paraOtraPersona ? " estaría tomando " : " estarías tomando ")
            + formatear(diariaCargada) + " mg por día. ";

        if (diariaCargada > max) {
            // Muy por encima del techo huele a error de carga; apenas por
            // encima puede ser perfectamente lo que indicó el médico.
            Nivel nivel = (max > 0 && diariaCargada / max >= FACTOR_ALTO)
                ? Nivel.ALTO : Nivel.REVISAR;
            return new Aviso(nivel,
                cargado + "Para " + formatear(peso) + " kg, lo habitual de "
                    + nombre + " es " + rango + ". Revisalo con "
                    + suMedico(paraOtraPersona)
                    + (nivel == Nivel.ALTO ? " antes de tomarlo." : "."),
                rango, true);
        }

        if (diariaCargada < min) {
            return new Aviso(Nivel.REVISAR,
                cargado + "Para " + formatear(peso) + " kg, lo habitual de "
                    + nombre + " es " + rango + ". Puede estar bien si "
                    + suMedico(paraOtraPersona)
                    + " lo indicó así; si no, revisá la receta.",
                rango, true);
        }

        return SIN_AVISO;
    }

    /**
     * Compara el total diario contra el techo máximo del medicamento.
     *
     * POR QUÉ ESTO EXISTE, SI YA ESTABA EL CHEQUEO POR PESO. El rango en
     * mg por kilo es la forma de dosificar en pediatría. En adultos casi
     * todo se indica en dosis fijas: nadie receta enalapril por kilo. El
     * catálogo de Vimed es de medicamentos de adulto mayor, así que la
     * columna mg/kg iba a quedar vacía para los 38, y con ella vacía el
     * chequeo por perfil no se disparaba nunca. Quedaba una función
     * escrita, probada y muerta.
     *
     * Lo que sí está definido para un adulto, y figura en la ficha técnica
     * de cada producto, es el techo diario: 4000 mg de paracetamol, 2400
     * de ibuprofeno, 40 de enalapril. Ese número no depende del peso, y
     * compararlo contra el total que cargó la persona atrapa el caso real:
     * la frecuencia de más. 500 mg de paracetamol está perfecto; 500 mg
     * cada 4 horas son 3000, y cada 2 horas son 6000, que es daño
     * hepático. La dosis por toma no tiene nada de raro en ninguno de los
     * tres casos, así que el chequeo contra la dosis habitual los deja
     * pasar a todos.
     *
     * Sigue sin ser una indicación: el techo es el máximo de ficha
     * técnica, no lo que le corresponde a esta persona.
     */
    private static Aviso revisarTechoDiario(CatalogoMedicamento ref, float dosis,
                                            String unidad, int tomasPorDia,
                                            boolean paraOtraPersona) {
        float tope = ref.getDosisMaxDia();
        if (tope <= 0) return SIN_AVISO;

        // El techo está expresado en la unidad del catálogo. Si la persona
        // cargó otra, los números no son comparables y del desajuste de
        // unidad ya avisó el chequeo de siempre.
        String unidadRef = ref.getUnidad();
        if (!mismaUnidad(unidad, unidadRef)) return SIN_AVISO;
        if (unidadRef == null || unidadRef.trim().isEmpty()) return SIN_AVISO;

        float diaria = dosis * tomasPorDia;
        if (diaria <= tope) return SIN_AVISO;

        // Pasarse del techo al doble o más no es una indicación agresiva:
        // es casi con seguridad una frecuencia mal cargada. Por eso el
        // umbral acá es 2 y no el 5 del chequeo contra la dosis habitual,
        // donde el número de referencia es mucho más blando.
        boolean grave = diaria / tope >= FACTOR_REVISAR;

        String nombre = ref.getNombreComercial() != null
            ? ref.getNombreComercial() : "este medicamento";

        return new Aviso(grave ? Nivel.ALTO : Nivel.REVISAR,
            "Con " + formatear(dosis) + " " + unidadRef + " " + vecesAlDia(tomasPorDia)
                + (paraOtraPersona ? " estaría tomando " : " estarías tomando ")
                + formatear(diaria) + " " + unidadRef + " por día. El máximo habitual de "
                + nombre + " es " + formatear(tope) + " " + unidadRef + " por día. Revisalo con "
                + suMedico(paraOtraPersona)
                + (grave ? " antes de tomarlo." : "."),
            formatear(tope) + " " + unidadRef + " por día", true);
    }

    /**
     * Aviso de adulto mayor. No propone una dosis nueva: cuánto se reduce
     * depende de la función renal de cada persona, y la app no la conoce.
     * Lo único que puede hacer es marcar que este medicamento es de los que
     * conviene conversar.
     */
    private static Aviso revisarEdad(CatalogoMedicamento ref, PerfilClinico perfil, boolean paraOtraPersona) {
        if (perfil == null) return SIN_AVISO;
        if (!ref.isAjustarEnMayores() || !perfil.esAdultoMayor()) return SIN_AVISO;

        String nota = ref.getNotaMayores();
        String nombre = ref.getNombreComercial() != null
            ? ref.getNombreComercial() : "Este medicamento";

        return new Aviso(Nivel.REVISAR,
            (nota != null && !nota.trim().isEmpty())
                ? nota.trim()
                : nombre + " suele indicarse en dosis más bajas después de los "
                    + PerfilClinico.EDAD_MAYOR + " años. Preguntale a "
                    + suMedico(paraOtraPersona)
                    + (paraOtraPersona
                        ? " si la suya es la que le corresponde."
                        : " si la tuya es la que te corresponde."),
            null, true);
    }

    /** "una vez al día", "dos veces al día", "3 veces al día". */
    private static String vecesAlDia(int tomas) {
        if (tomas == 1) return "una vez al día";
        if (tomas == 2) return "dos veces al día";
        return tomas + " veces al día";
    }

    /**
     * @param referencia entrada del catálogo, o null si el medicamento no
     *        está — en ese caso no se avisa nada: no sabemos qué es
     *        "habitual" para algo que no conocemos, y un aviso inventado es
     *        peor que ningún aviso.
     */
    public static Aviso revisar(CatalogoMedicamento referencia, float dosis, String unidad) {
        return revisar(referencia, dosis, unidad, false);
    }

    private static Aviso revisar(CatalogoMedicamento referencia, float dosis,
                                 String unidad, boolean paraOtraPersona) {
        if (referencia == null) return SIN_AVISO;
        if (dosis <= 0) return SIN_AVISO;

        float habitual = referencia.getDosisComun();
        if (habitual <= 0) return SIN_AVISO;

        String unidadRef = referencia.getUnidad();
        String nombre = referencia.getNombreComercial() != null
            ? referencia.getNombreComercial() : "este medicamento";
        String habitualTxt = formatear(habitual) + (unidadRef != null ? " " + unidadRef : "");

        // Unidad distinta: comparar los números no significaría nada
        // (5 ml y 5 mg no son cantidades comparables), así que el aviso es
        // sobre la unidad y ahí termina.
        if (!mismaUnidad(unidad, unidadRef)) {
            return new Aviso(Nivel.REVISAR,
                nombre + " suele venir en " + unidadRef + " y cargaste "
                    + formatear(dosis) + " " + (unidad != null ? unidad : "")
                    + ". Revisá la unidad en la caja o en la receta.",
                habitualTxt);
        }

        float factor = dosis / habitual;
        boolean esMayor = factor > 1;
        // Un factor de 0,2 se lee igual de lejos que uno de 5: lo damos vuelta.
        float veces = esMayor ? factor : 1f / factor;

        if (veces >= FACTOR_ALTO) {
            return new Aviso(Nivel.ALTO,
                "Cargaste " + formatear(dosis) + " " + unidad + " de " + nombre
                    + ", que es " + formatear(veces) + " veces "
                    + (esMayor ? "más" : "menos") + " que la dosis habitual ("
                    + habitualTxt + "). Fijate que no se haya colado un cero de "
                    + (esMayor ? "más" : "menos") + ".",
                habitualTxt);
        }

        if (veces >= FACTOR_REVISAR) {
            return new Aviso(Nivel.REVISAR,
                "La dosis habitual de " + nombre + " es " + habitualTxt
                    + ". Cargaste " + formatear(dosis) + " " + unidad
                    + ". Puede estar bien si " + suMedico(paraOtraPersona)
                    + " lo indicó así; si no, revisá la receta.",
                habitualTxt);
        }

        return SIN_AVISO;
    }

    // ═══ Helpers ═══════════════════════════════════════════════

    /** Compara unidades sin distinguir mayúsculas ni espacios. */
    static boolean mismaUnidad(String a, String b) {
        // Si falta alguna de las dos no inventamos un aviso de unidad: el
        // catálogo puede tener el campo vacío.
        if (a == null || b == null) return true;
        String na = a.trim().toLowerCase(Locale.ROOT);
        String nb = b.trim().toLowerCase(Locale.ROOT);
        if (na.isEmpty() || nb.isEmpty()) return true;
        return na.equals(nb);
    }

    /** "500" en vez de "500.0"; "2,5" con un decimal cuando hace falta. */
    static String formatear(float v) {
        if (v == Math.round(v)) return String.valueOf(Math.round(v));
        return String.format(Locale.getDefault(), "%.1f", v);
    }
}
