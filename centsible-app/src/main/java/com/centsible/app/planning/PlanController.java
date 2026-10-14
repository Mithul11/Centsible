package com.centsible.app.planning;

import com.centsible.app.planning.PlanningDtos.CreatePlanRequest;
import com.centsible.app.planning.PlanningDtos.OptionalVersionRequest;
import com.centsible.app.planning.PlanningDtos.PlanLineRequest;
import com.centsible.app.planning.PlanningDtos.PlanResponse;
import com.centsible.app.planning.PlanningDtos.PlannedEventRequest;
import com.centsible.app.planning.PlanningDtos.PlannedEventResponse;
import com.centsible.app.planning.PlanningDtos.UpdatePlanRequest;
import com.centsible.app.planning.PlanningDtos.UpdatePlannedEventRequest;
import com.centsible.app.planning.PlanningDtos.VersionRequest;
import com.centsible.app.security.CurrentUser;
import com.centsible.app.security.SessionOnly;
import com.centsible.core.plan.PlanService;
import com.centsible.core.plan.PlanService.EventDetails;
import com.centsible.core.plan.PlanService.EventView;
import com.centsible.core.plan.PlanService.PlanView;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Planned one-off events and monthly plans. Plans are created as drafts. Approval is {@link SessionOnly}: a personal
 * access token (and so any agent or external client) can draft a plan but never approve it.
 */
@RestController
@RequestMapping("/api")
public class PlanController {

    private final PlanService plans;

    public PlanController(PlanService plans) {
        this.plans = plans;
    }

    // ------------------------------------------------------------------ planned events

    @PostMapping("/planned-events")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public ResponseEntity<PlannedEventResponse> createEvent(@Valid @RequestBody PlannedEventRequest request,
                                                            Authentication authentication) {
        EventView view = plans.createEvent(CurrentUser.id(authentication), details(request));
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(view.id()).toUri()).body(PlannedEventResponse.from(view));
    }

    @GetMapping("/planned-events")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public List<PlannedEventResponse> listEvents(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            Authentication authentication) {
        return plans.listEvents(CurrentUser.id(authentication), from, to).stream()
                .map(PlannedEventResponse::from)
                .toList();
    }

    @GetMapping("/planned-events/{id}")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public PlannedEventResponse getEvent(@PathVariable UUID id, Authentication authentication) {
        return PlannedEventResponse.from(plans.getEvent(CurrentUser.id(authentication), id));
    }

    @PutMapping("/planned-events/{id}")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public PlannedEventResponse updateEvent(@PathVariable UUID id, @Valid @RequestBody UpdatePlannedEventRequest request,
                                            Authentication authentication) {
        return PlannedEventResponse.from(plans.updateEvent(CurrentUser.id(authentication), id,
                request.expectedVersion(), details(request.event())));
    }

    @PostMapping("/planned-events/{id}/cancellation")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public PlannedEventResponse cancelEvent(@PathVariable UUID id, @Valid @RequestBody VersionRequest request,
                                            Authentication authentication) {
        return PlannedEventResponse.from(plans.cancelEvent(CurrentUser.id(authentication), id,
                request.expectedVersion()));
    }

    // ------------------------------------------------------------------ monthly plans

    @PostMapping("/plans")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public ResponseEntity<PlanResponse> createDraft(@Valid @RequestBody CreatePlanRequest request,
                                                    Authentication authentication) {
        PlanView view = plans.createDraft(CurrentUser.id(authentication), PlanningDtos.month(request.month(), null),
                request.note(), request.lines().stream().map(PlanLineRequest::toLine).toList());
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(view.id()).toUri()).body(PlanResponse.from(view));
    }

    /**
     * {@code month} ({@code yyyy-MM}) filters; without it all plans are listed, newest month first. Discarded plans
     * are left out unless {@code includeDiscarded=true}.
     */
    @GetMapping("/plans")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public List<PlanResponse> listPlans(@RequestParam(required = false) String month,
                                        @RequestParam(defaultValue = "false") boolean includeDiscarded,
                                        Authentication authentication) {
        return plans.listPlans(CurrentUser.id(authentication), PlanningDtos.month(month, null), includeDiscarded)
                .stream()
                .map(PlanResponse::from)
                .toList();
    }

    @GetMapping("/plans/{id}")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public PlanResponse getPlan(@PathVariable UUID id, Authentication authentication) {
        return PlanResponse.from(plans.getPlan(CurrentUser.id(authentication), id));
    }

    /** Replaces a draft's note and lines. An approved plan cannot be changed (409). */
    @PutMapping("/plans/{id}")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public PlanResponse updateDraft(@PathVariable UUID id, @Valid @RequestBody UpdatePlanRequest request,
                                    Authentication authentication) {
        return PlanResponse.from(plans.updateDraft(CurrentUser.id(authentication), id, request.expectedVersion(),
                request.note(), request.lines().stream().map(PlanLineRequest::toLine).toList()));
    }

    /** The explicit user approval. Interactive sessions only. */
    @PostMapping("/plans/{id}/approval")
    @SessionOnly
    public PlanResponse approve(@PathVariable UUID id, @Valid @RequestBody VersionRequest request,
                                Authentication authentication) {
        return PlanResponse.from(plans.approve(CurrentUser.id(authentication), id, request.expectedVersion()));
    }

    /**
     * Discards a draft; it is kept with status DISCARDED and can no longer be edited or approved. Discarding again
     * returns the plan unchanged; an approved plan cannot be discarded (409). The body is optional: when it carries
     * {@code expectedVersion}, a stale version is a 409.
     */
    @PostMapping("/plans/{id}/discard")
    @PreAuthorize("hasAuthority('SCOPE_plan:write')")
    public PlanResponse discard(@PathVariable UUID id,
                                @Valid @RequestBody(required = false) OptionalVersionRequest request,
                                Authentication authentication) {
        return PlanResponse.from(plans.discard(CurrentUser.id(authentication), id, OptionalVersionRequest.of(request)));
    }

    private static EventDetails details(PlannedEventRequest request) {
        return new EventDetails(request.title(), request.kind(), PlanningDtos.money(request.amount(), request.currency()),
                request.date(), request.category(), request.note());
    }
}
