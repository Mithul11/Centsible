package com.centsible.core.importing;

import com.centsible.core.importing.email.PendingEmailImport;
import com.centsible.core.importing.email.PendingEmailImportRepository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A list-backed {@link PendingEmailImportRepository} for unit tests. */
final class InMemoryPendingEmails {

    final List<PendingEmailImport> rows = new ArrayList<>();
    final PendingEmailImportRepository mock = mock(PendingEmailImportRepository.class);

    @SuppressWarnings("unchecked")
    InMemoryPendingEmails() {
        when(mock.save(any(PendingEmailImport.class))).thenAnswer(inv -> {
            PendingEmailImport row = inv.getArgument(0);
            rows.add(row);
            return row;
        });
        when(mock.existsByUserIdAndMessageKey(any(UUID.class), anyString())).thenAnswer(inv -> rows.stream()
                .anyMatch(r -> r.getUserId().equals(inv.getArgument(0)) && r.getMessageKey().equals(inv.getArgument(1))));
        when(mock.findByUserIdAndStatusOrderByReceivedAtAsc(any(UUID.class), any(PendingEmailImport.Status.class)))
                .thenAnswer(inv -> rows.stream()
                        .filter(r -> r.getUserId().equals(inv.getArgument(0)) && r.getStatus() == inv.getArgument(1))
                        .sorted(Comparator.comparing(PendingEmailImport::getReceivedAt)).toList());
        when(mock.findByUserIdAndIdIn(any(UUID.class), anyCollection())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(1);
            return rows.stream().filter(r -> r.getUserId().equals(inv.getArgument(0)) && ids.contains(r.getId()))
                    .toList();
        });
    }
}
