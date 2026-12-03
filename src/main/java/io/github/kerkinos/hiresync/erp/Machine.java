package io.github.kerkinos.hiresync.erp;

/**
 * A machine as the ERP describes it. The record lists only what the connector uses.
 * The ERP sends more fields than these, and the JSON library ignores the ones the record does not name.
 * Some machines have no serial number in the ERP; serialNumber is then null.
 */
public record Machine(long machineId, String stockNumber, String serialNumber, Fleet fleet, State state) {

    public enum Fleet { HIRE, SALES }

    public enum State { IN_YARD, ON_HIRE, IN_WORKSHOP, SOLD }
}
