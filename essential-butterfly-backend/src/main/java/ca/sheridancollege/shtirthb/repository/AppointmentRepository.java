package ca.sheridancollege.shtirthb.repository;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import ca.sheridancollege.shtirthb.model.Appointment;

public interface AppointmentRepository
        extends JpaRepository<Appointment, Long> {

    // Requests that are waiting or accepted and touch the given period.
    @Query("""
            select a
              from Appointment a
             where a.status in ('REQUESTED', 'CONFIRMED')
               and a.startsAt < :end
               and a.endsAt > :start
            """)
    List<Appointment> findActiveBetween(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);

    @Query("""
            select case when count(a) > 0 then true else false end
              from Appointment a
             where a.status in ('REQUESTED', 'CONFIRMED')
               and a.startsAt < :end
               and a.endsAt > :start
            """)
    boolean existsActiveBetween(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);

    @Query("""
            select a
              from Appointment a
             where a.client.id = :clientId
             order by a.startsAt desc
            """)
    List<Appointment> findAllForClient(@Param("clientId") Long clientId);

    /*
     * Every appointment (newest first), optionally narrowed to one status and
     * to the clients whose name, e-mail address or phone number contains the
     * search text. "all" = true skips the text search.
     */
    @Query("""
            select a
              from Appointment a
              left join a.client c
             where (:status = '' or a.status = :status)
               and (:all = true
                    or lower(c.fullName) like :pattern
                    or c.phoneNumber like :pattern
                    or exists (
                        select e.id
                          from AccountEmail e
                         where e.clientUser = c
                           and e.email like :pattern))
             order by a.startsAt desc
            """)
    List<Appointment> search(
            @Param("status") String status,
            @Param("all") boolean all,
            @Param("pattern") String pattern);

    // UC-18: a client's requested or confirmed appointments that have not started.
    @Query("""
            select a
              from Appointment a
             where a.client.id = :clientId
               and a.status in ('REQUESTED', 'CONFIRMED')
               and a.startsAt > :now
             order by a.startsAt
            """)
    List<Appointment> findUpcomingForClient(
            @Param("clientId") Long clientId,
            @Param("now") LocalDateTime now);

    // UC-18: the appointments that were cancelled with this reason since a time.
    @Query("""
            select a
              from Appointment a
             where a.client.id = :clientId
               and a.status = 'CANCELLED'
               and a.statusReason = :reason
               and a.updatedAt >= :since
             order by a.startsAt
            """)
    List<Appointment> findCancelledForClientSince(
            @Param("clientId") Long clientId,
            @Param("reason") String reason,
            @Param("since") LocalDateTime since);

    // UC-19: how many appointments this client requested in [from, to).
    @Query("""
            select count(a)
              from Appointment a
             where a.client.id = :clientId
               and a.requestedAt >= :from
               and a.requestedAt < :to
            """)
    long countRequestedBetween(
            @Param("clientId") Long clientId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    /*
     * UC-19: how many bookings this client cancelled in [from, to).
     * A cancelled row never changes again, so updated_at is when it was
     * cancelled.
     */
    @Query("""
            select count(a)
              from Appointment a
             where a.client.id = :clientId
               and a.status = 'CANCELLED'
               and a.cancelledBy = 'CLIENT'
               and a.updatedAt >= :from
               and a.updatedAt < :to
            """)
    long countClientCancellationsBetween(
            @Param("clientId") Long clientId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    // UC-19: the newest client cancellations, for the admin dashboard badge.
    @Query("""
            select a.id
              from Appointment a
             where a.status = 'CANCELLED'
               and a.cancelledBy = 'CLIENT'
             order by a.updatedAt desc, a.id desc
            """)
    List<Long> findClientCancellationIds(Pageable page);

    // Accepted appointments whose time has passed become Completed.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Appointment a
               set a.status = 'COMPLETED',
                   a.updatedAt = :now
             where a.status = 'CONFIRMED'
               and a.endsAt <= :now
            """)
    int completeFinished(@Param("now") LocalDateTime now);
}
