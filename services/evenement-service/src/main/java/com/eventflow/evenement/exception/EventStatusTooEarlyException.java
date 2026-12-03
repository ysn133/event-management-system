package com.eventflow.evenement.exception;

import com.eventflow.evenement.domain.EvenementStatut;

public class EventStatusTooEarlyException extends RuntimeException {
    public EventStatusTooEarlyException(EvenementStatut status) {
        super(status == EvenementStatut.EN_COURS
                ? "L’événement ne peut pas passer en cours avant sa date et son heure de début."
                : "L’événement ne peut pas être marqué comme terminé avant sa date et son heure de fin.");
    }
}
