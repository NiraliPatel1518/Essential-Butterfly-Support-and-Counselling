package ca.sheridancollege.shtirthb.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import ca.sheridancollege.shtirthb.model.ClientUser;

public interface ClientUserRepository extends JpaRepository<ClientUser, Long> {

    // Finds the client whose SIGN-IN (primary) address this is.
    @Query("""
            select c
              from ClientUser c
              join c.emails e
             where e.primaryEmail = true
               and e.email = lower(:email)
            """)
    Optional<ClientUser> findByEmail(@Param("email") String email);

    // True if any client holds this address (verified or not).
    @Query("""
            select case when count(e) > 0 then true else false end
              from AccountEmail e
             where e.clientUser is not null
               and e.email = lower(:email)
            """)
    boolean existsByEmail(@Param("email") String email);

    // True if ANOTHER client already has this verified phone number.
    boolean existsByPhoneNumberAndIdNot(String phoneNumber, Long id);

    // UC-18: every client with their e-mail addresses (one query), newest first.
    @Query("""
            select distinct c
              from ClientUser c
              left join fetch c.emails
             order by c.createdAt desc, c.id desc
            """)
    List<ClientUser> findAllForAdmin();

    /*
     * UC-18: for the request filter. Empty = no account with this sign-in
     * address, true = the account is disabled, false = it is active. Only one
     * value is read, so it is cheap on every client request.
     */
    @Query("""
            select case when c.disabledAt is null then false else true end
              from ClientUser c
              join c.emails e
             where e.primaryEmail = true
               and e.email = lower(:email)
            """)
    Optional<Boolean> findDisabledFlagByEmail(@Param("email") String email);

    /*
     * UC-18: read straight from the database (not from an entity that was
     * loaded earlier), so a booking that waited for the lock sees an account
     * that was disabled in the meantime.
     */
    @Query("""
            select case when count(c) > 0 then true else false end
              from ClientUser c
             where c.id = :id
               and c.disabledAt is not null
            """)
    boolean isDisabled(@Param("id") Long id);
}