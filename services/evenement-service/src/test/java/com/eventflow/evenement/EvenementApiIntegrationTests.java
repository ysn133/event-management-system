package com.eventflow.evenement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.OffsetDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.eventflow.evenement.domain.Evenement;
import com.eventflow.evenement.repository.EvenementRepository;

@ActiveProfiles("test")
@AutoConfigureMockMvc
@org.springframework.security.test.context.support.WithMockUser
@SpringBootTest
class EvenementApiIntegrationTests {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-04T09:00:00Z");

    @MockitoBean
    private Clock eventClock;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EvenementRepository evenementRepository;

    @BeforeEach
    void setUp() {
        when(eventClock.instant()).thenReturn(NOW.toInstant());
        evenementRepository.deleteAll();
    }

    @AfterEach
    void cleanUp() {
        evenementRepository.deleteAll();
    }

    @Test
    void createsEventWithDefaultStatus() throws Exception {
        mockMvc.perform(post("/api/evenements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "organisateurId": 21,
                                  "titre": "Architecture conference",
                                  "description": "Annual team conference",
                                  "dateDebut": "2026-12-10T09:00:00Z",
                                  "dateFin": "2026-12-10T18:00:00Z",
                                  "lieu": "Casablanca"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.organisateurId").value(21))
                .andExpect(jsonPath("$.titre").value("Architecture conference"))
                .andExpect(jsonPath("$.dateDebut").value("2026-12-10T09:00:00Z"))
                .andExpect(jsonPath("$.dateFin").value("2026-12-10T18:00:00Z"))
                .andExpect(jsonPath("$.statut").value("PLANIFIE"));

        assertThat(evenementRepository.findAll()).hasSize(1);
    }

    @Test
    void getsAndFiltersEventsByOrganizer() throws Exception {
        Evenement first = saveEvent(31L, "First event");
        saveEvent(31L, "Second event");
        saveEvent(32L, "Other organizer event");

        mockMvc.perform(get("/api/evenements/{id}", first.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first.getId()))
                .andExpect(jsonPath("$.titre").value("First event"));

        mockMvc.perform(get("/api/evenements")
                        .queryParam("organisateurId", "31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content.length()").value(2));

        mockMvc.perform(get("/api/evenements"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void searchesFiltersSortsAndPaginatesEvents() throws Exception {
        saveEvent(31L, "Architecture workshop");
        saveEvent(31L, "Architecture conference");
        saveEvent(32L, "Marketing conference");

        mockMvc.perform(get("/api/evenements")
                        .queryParam("q", "architecture")
                        .queryParam("organisateurId", "31")
                        .queryParam("statut", "PLANIFIE")
                        .queryParam("page", "0")
                        .queryParam("size", "1")
                        .queryParam("sort", "titre,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].titre").value("Architecture conference"));
    }

    @Test
    void rejectsInvalidPaginationAndSort() throws Exception {
        mockMvc.perform(get("/api/evenements").queryParam("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SEARCH_PARAMETERS"));

        mockMvc.perform(get("/api/evenements").queryParam("sort", "unknown,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SEARCH_PARAMETERS"));
    }

    @Test
    void updatesEditableFieldsWithoutChangingOrganizer() throws Exception {
        Evenement evenement = saveEvent(41L, "Initial title");

        mockMvc.perform(put("/api/evenements/{id}", evenement.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "titre": "Updated title",
                                  "description": "Updated description",
                                  "dateDebut": "2026-12-11T10:00:00+01:00",
                                  "dateFin": "2026-12-11T20:00:00+01:00",
                                  "lieu": "Rabat",
                                  "statut": "CONFIRME"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(evenement.getId()))
                .andExpect(jsonPath("$.organisateurId").value(41))
                .andExpect(jsonPath("$.titre").value("Updated title"))
                .andExpect(jsonPath("$.lieu").value("Rabat"))
                .andExpect(jsonPath("$.statut").value("CONFIRME"));

        Evenement updated = evenementRepository.findById(evenement.getId()).orElseThrow();
        assertThat(updated.getOrganisateurId()).isEqualTo(41L);
        assertThat(updated.getTitre()).isEqualTo("Updated title");
    }

    @Test
    void updatesStatusAndRejectsSkippedTransition() throws Exception {
        Evenement evenement = saveEvent(41L, "Lifecycle event");

        mockMvc.perform(patch("/api/evenements/{id}/statut", evenement.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statut\":\"CONFIRME\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value("CONFIRME"));

        mockMvc.perform(patch("/api/evenements/{id}/statut", evenement.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statut\":\"TERMINE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
    }

    @Test
    void rejectsEarlyStatusOnPatchAndOnFullUpdateWithoutSaving() throws Exception {
        var now = NOW;
        var current = evenementRepository.saveAndFlush(new Evenement(41L, "Ongoing", null,
                now.minusHours(1), now.plusHours(1), "Rabat", "EN_COURS"));
        mockMvc.perform(patch("/api/evenements/{id}/statut", current.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statut\":\"TERMINE\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EVENT_STATUS_TOO_EARLY"));
        mockMvc.perform(put("/api/evenements/{id}", current.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"titre":"Ongoing","dateDebut":"%s","dateFin":"%s","statut":"TERMINE"}
                                """.formatted(now.minusHours(1), now.plusHours(2))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EVENT_STATUS_TOO_EARLY"));
        assertThat(evenementRepository.findById(current.getId()).orElseThrow().getStatut()).isEqualTo("EN_COURS");
    }

    @Test
    void rejectsCreatingAnEventWithAPastStart() throws Exception {
        mockMvc.perform(post("/api/evenements").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"organisateurId":21,"titre":"Past start","dateDebut":"%s","dateFin":"%s"}
                                """.formatted(NOW.minusHours(1), NOW.plusHours(1))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_PERIOD"))
                .andExpect(jsonPath("$.message").value("La date et l’heure de début doivent être dans le futur."));
        assertThat(evenementRepository.count()).isZero();
    }

    @Test
    void rejectsInvalidDataAndInvalidDatePeriod() throws Exception {
        mockMvc.perform(post("/api/evenements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "organisateurId": 0,
                                  "titre": " ",
                                  "dateFin": "2026-12-10T18:00:00Z"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath(
                        "$.fieldErrors[*].field",
                        hasItems("organisateurId", "titre", "dateDebut")));

        mockMvc.perform(post("/api/evenements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "organisateurId": 51,
                                  "titre": "Invalid period",
                                  "dateDebut": "2026-12-10T18:00:00Z",
                                  "dateFin": "2026-12-10T09:00:00Z"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_EVENT_PERIOD"));
    }

    @Test
    void returnsNotFoundForMissingEvent() throws Exception {
        mockMvc.perform(get("/api/evenements/{id}", 999999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        mockMvc.perform(put("/api/evenements/{id}", 999999L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "titre": "Missing event",
                                  "dateDebut": "2026-12-10T09:00:00Z",
                                  "dateFin": "2026-12-10T18:00:00Z",
                                  "statut": "PLANIFIE"
                                }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        mockMvc.perform(delete("/api/evenements/{id}", 999999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void deletesExistingEvent() throws Exception {
        Evenement evenement = saveEvent(61L, "Event to delete");

        mockMvc.perform(delete("/api/evenements/{id}", evenement.getId()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(evenementRepository.existsById(evenement.getId())).isFalse();
    }

    @Test
    void allowsRequestsFromConfiguredFrontendOrigin() throws Exception {
        mockMvc.perform(options("/api/evenements")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        "Access-Control-Allow-Origin",
                        "http://localhost:5173"))
                .andExpect(header().string(
                        "Access-Control-Allow-Methods",
                        "GET,POST,PUT,PATCH,DELETE,OPTIONS"));
    }

    private Evenement saveEvent(Long organisateurId, String titre) {
        return evenementRepository.saveAndFlush(new Evenement(
                organisateurId,
                titre,
                null,
                OffsetDateTime.parse("2026-12-10T09:00:00Z"),
                OffsetDateTime.parse("2026-12-10T18:00:00Z"),
                "Casablanca",
                "PLANIFIE"));
    }
}
