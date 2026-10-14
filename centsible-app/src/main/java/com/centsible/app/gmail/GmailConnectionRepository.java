package com.centsible.app.gmail;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface GmailConnectionRepository extends JpaRepository<GmailConnection, UUID> {

    @Query("select c.userId from GmailConnection c where c.status = com.centsible.app.gmail.GmailConnection.Status.CONNECTED")
    List<UUID> connectedUserIds();
}
