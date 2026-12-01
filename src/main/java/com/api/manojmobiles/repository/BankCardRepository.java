package com.api.manojmobiles.repository;

import com.api.manojmobiles.entity.BankCard;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface BankCardRepository extends JpaRepository<BankCard, UUID> {

    List<BankCard> findAllByOrderByDisplayOrderAscNameAsc();

    List<BankCard> findByIsActiveTrueOrderByDisplayOrderAscNameAsc();

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);
}
