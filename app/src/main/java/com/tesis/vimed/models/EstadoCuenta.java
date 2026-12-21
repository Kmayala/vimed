package com.tesis.vimed.models;

/** Fila que devuelve la función estado_de_mi_cuenta(). */
public class EstadoCuenta {

    private boolean bloqueado;
    private String  motivo;

    public boolean estaBloqueado() { return bloqueado; }

    /** Lo escribe quien bloquea, y se le muestra tal cual a la persona. */
    public String getMotivo() { return motivo; }
}
