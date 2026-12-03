-- =============================================================
-- VIMED — Techo diario y ajuste en adultos mayores
-- =============================================================
-- Llena las columnas que creó supabase_perfil_clinico.sql y que
-- hasta ahora estaban vacías para los 38 medicamentos:
--
--     dosis_max_dia       techo diario, en la unidad del catálogo
--     ajustar_en_mayores  marca los que piden conversación a los 65
--     nota_mayores        la frase que la app muestra tal cual
--
-- Correr en: Supabase Dashboard → SQL Editor → New query → Run.
-- Es idempotente: se puede volver a correr sin duplicar nada.
--
--
-- POR QUÉ ESTE ARCHIVO NO LLENA dosis_mg_kg_dia_min/max
-- ─────────────────────────────────────────────────────────────
-- Porque no corresponde. El mg por kilo es la forma de dosificar
-- en pediatría. En adultos casi todo va en dosis fija: nadie
-- receta enalapril ni losartán por kilo de peso. Este catálogo es
-- de medicamentos de adulto mayor, así que esas dos columnas
-- quedan en NULL a propósito, y no por falta de datos.
--
-- Lo que sí está definido para un adulto, y figura en la ficha
-- técnica de cada producto, es el techo diario. Ese es el número
-- que se carga acá.
--
--
-- DE DÓNDE SALEN ESTOS NÚMEROS, Y QUÉ FALTA HACER
-- ─────────────────────────────────────────────────────────────
-- Son las dosis máximas diarias de adulto de las fichas técnicas
-- de cada principio activo, y las marcas de adulto mayor siguen
-- los criterios de Beers de la American Geriatrics Society, que
-- es la referencia estándar sobre medicación potencialmente
-- inapropiada en mayores de 65.
--
-- IGUAL QUE CON LAS INTERACCIONES: esto es un borrador. Antes de
-- presentarlo como verificado hay que contrastar cada fila contra
-- la ficha técnica del producto que se consigue en Paraguay, y
-- conviene que lo revise un profesional. La presentación local
-- puede diferir.
--
-- El riesgo de equivocarse acá es bajo pero conviene entenderlo:
-- la app nunca bloquea una carga ni propone una dosis. Lo único
-- que hace con estos datos es mostrar un cartel que dice
-- "revisalo con tu médico". Un techo mal cargado produce un
-- cartel de más o uno de menos, no una indicación equivocada.
--
--
-- SIETE MEDICAMENTOS QUEDAN SIN TECHO, A PROPÓSITO
-- ─────────────────────────────────────────────────────────────
-- Warfarina         la dosis se ajusta por el INR de cada persona
-- Insulina NPH      en UI y totalmente individualizada
-- Levotiroxina      se ajusta por el análisis de tiroides
-- Clopidogrel       el máximo depende de si es carga o mantenimiento
-- Carbonato calcio  600 mg es de la sal, no del calcio elemental
-- Alendronato       es semanal: un techo diario no significa nada
-- Complejo B        la unidad es "g" y no tiene un techo definido
--
-- En todos ellos el chequeo contra la dosis habitual sigue
-- funcionando, que es el que atrapa el cero de más.
-- =============================================================


-- ── 1. TECHO DIARIO ──────────────────────────────────────────
-- Un solo UPDATE con una tabla de valores, para que se lea como
-- la tabla que es y no como treinta y un sentencias sueltas.

UPDATE public.catalogo_medicamentos AS c
   SET dosis_max_dia = v.tope
  FROM (VALUES
    -- Cardiovascular
    ('Enalapril',                40.0),
    ('Losartán',                100.0),
    ('Amlodipina',               10.0),
    ('Atenolol',                100.0),
    ('Carvedilol',              100.0),   -- 50 en hipertensión, 100 en insuficiencia cardíaca
    ('Hidroclorotiazida',       100.0),   -- 50 como antihipertensivo, 100 en edemas
    ('Furosemida',              600.0),   -- lo habitual es 40-80; 600 es el máximo de ficha
    ('Atorvastatina',            80.0),
    ('Simvastatina',             40.0),
    ('Ácido acetilsalicílico', 4000.0),   -- techo como analgésico; como antiagregante son 100
    -- Diabetes
    ('Metformina',             2550.0),   -- liberación inmediata; la prolongada son 2000
    ('Glibenclamida',            20.0),
    -- Gastro
    ('Omeprazol',                40.0),
    ('Pantoprazol',              80.0),
    ('Ranitidina',              300.0),
    -- Analgésicos
    ('Paracetamol',            4000.0),   -- baja a 3000 en adulto mayor: ver nota más abajo
    ('Ibuprofeno',             2400.0),   -- 1200 en venta libre, 2400 bajo receta
    ('Diclofenac',              150.0),
    ('Tramadol',                400.0),   -- baja a 300 después de los 75
    -- Urológico
    ('Tamsulosina',               0.8),
    -- Suplementos
    ('Colecalciferol',         4000.0),   -- UI: límite superior tolerable para adultos
    ('Sulfato ferroso',         600.0),
    -- Ansiolíticos y sueño
    ('Alprazolam',                4.0),
    ('Clonazepam',                4.0),   -- 4 en pánico; en epilepsia puede ser mayor
    ('Zolpidem',                 10.0),   -- 5 en adulto mayor: ver nota más abajo
    -- Respiratorio (inhaladores, en mcg)
    ('Salbutamol',              800.0),
    ('Budesonida',             1600.0),
    -- Antialérgicos
    ('Loratadina',               10.0),
    ('Cetirizina',               10.0),
    -- Neurológico
    ('Memantina',                20.0),
    ('Donepezilo',               23.0)
  ) AS v(principio, tope)
 WHERE c.principio_activo = v.principio;


-- ── 2. AJUSTE EN ADULTOS MAYORES ─────────────────────────────
-- Diez de los treinta y ocho. La marca no dice "está mal": dice
-- "esto es de lo que conviene hablar con el médico a los 65".
--
-- Las notas están escritas sin "tu" ni "su" a propósito. La app
-- las muestra tal cual, y el mismo texto lo puede estar leyendo
-- el adulto mayor o el familiar que carga por él.

UPDATE public.catalogo_medicamentos AS c
   SET ajustar_en_mayores = TRUE,
       nota_mayores       = v.nota
  FROM (VALUES
    ('Alprazolam',
     'Después de los 65, este tipo de calmante aumenta el riesgo de caídas y de confusión, y suele indicarse en dosis más bajas. Conviene conversarlo con el médico.'),

    ('Clonazepam',
     'Después de los 65, este tipo de calmante aumenta el riesgo de caídas y de confusión. Su efecto dura muchas horas, así que suele indicarse en dosis más bajas. Conviene conversarlo con el médico.'),

    ('Zolpidem',
     'Después de los 65 se recomienda la mitad de la dosis para dormir, por el riesgo de caídas durante la noche. Conviene consultarlo con el médico.'),

    ('Ibuprofeno',
     'Después de los 65, los antiinflamatorios tomados seguido pueden irritar el estómago y afectar el riñón y la presión. Conviene usarlos el menor tiempo posible y consultarlo con el médico.'),

    ('Diclofenac',
     'Después de los 65, los antiinflamatorios tomados seguido pueden irritar el estómago y afectar el riñón y la presión. Conviene usarlos el menor tiempo posible y consultarlo con el médico.'),

    ('Glibenclamida',
     'Después de los 65, esta pastilla para la diabetes puede bajar demasiado el azúcar y por mucho tiempo. Conviene preguntarle al médico si hay otra opción.'),

    ('Tramadol',
     'Después de los 75, el máximo baja a 300 mg por día. Además puede dar mareo y aumentar el riesgo de caídas. Conviene consultarlo con el médico.'),

    ('Paracetamol',
     'Después de los 65, o si hay problemas de hígado, el máximo diario suele bajar de 4000 a 3000 mg. Conviene confirmarlo con el médico.'),

    ('Omeprazol',
     'Tomado durante muchos meses seguidos, este protector gástrico se asocia en adultos mayores a más fracturas y a infecciones intestinales. Conviene revisar con el médico cada tanto si sigue haciendo falta.'),

    ('Pantoprazol',
     'Tomado durante muchos meses seguidos, este protector gástrico se asocia en adultos mayores a más fracturas y a infecciones intestinales. Conviene revisar con el médico cada tanto si sigue haciendo falta.')
  ) AS v(principio, nota)
 WHERE c.principio_activo = v.principio;


-- ── 3. REFRESCAR EL CACHE DE POSTGREST ───────────────────────
NOTIFY pgrst, 'reload schema';


-- ── 4. VERIFICACIÓN ──────────────────────────────────────────
-- Debería dar: 38 en total, 31 con techo, 10 marcados.

SELECT count(*)                                        AS total,
       count(dosis_max_dia)                            AS con_techo_diario,
       count(*) FILTER (WHERE ajustar_en_mayores)      AS marcados_para_mayores,
       count(dosis_mg_kg_dia_min)                      AS con_rango_por_peso
  FROM public.catalogo_medicamentos;

-- Y para mirarlo fila por fila:
--
-- SELECT nombre_comercial, principio_activo, dosis_comun, unidad,
--        dosis_max_dia, ajustar_en_mayores
--   FROM public.catalogo_medicamentos
--  ORDER BY categoria, nombre_comercial;


-- ── 5. APARTE: LA RANITIDINA ─────────────────────────────────
-- No es un tema de edad, así que no va marcada arriba, pero
-- conviene saberlo: la ranitidina fue retirada del mercado en
-- Estados Unidos, la Unión Europea y varios países de la región
-- en 2020, por una impureza encontrada en los lotes. Hoy no se
-- consigue en farmacia.
--
-- Tenerla en un catálogo de 2026 es raro y da para una pregunta
-- en la defensa. Si decidís sacarla, esto la oculta sin borrar
-- el historial de nadie que la tenga cargada. Está comentado a
-- propósito: es una decisión tuya, no mía.
--
-- UPDATE public.catalogo_medicamentos
--    SET activo = FALSE
--  WHERE principio_activo = 'Ranitidina';
